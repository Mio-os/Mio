package com.mine.mio.feature.pets

import com.mine.mio.core.domain.session.HistoryRuns
import com.mine.mio.core.domain.session.IndexedSessionEvent
import com.mine.mio.core.domain.session.SessionLogSource
import com.mine.mio.core.domain.session.field
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.session.SessionEventTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal data class PetTaskTrace(
    val rows: List<PetTraceRow>,
    val state: String? = null,
    val failure: String? = null,
    val error: String? = null,
)

internal sealed interface PetTraceRow {
    val key: String

    data class Message(override val key: String, val role: ChatRole, val text: String) : PetTraceRow
    data class Tool(override val key: String, val name: String, val result: PetToolResult?) : PetTraceRow
}

internal data class PetToolResult(val text: String, val failed: Boolean? = null)

internal class PetTaskTraceReader(
    private val logs: SessionLogSource,
    private val runs: HistoryRuns,
    private val message: suspend (String) -> ChatMessage?,
    private val precedingUser: suspend (sessionId: String, replyId: String) -> ChatMessage? = { _, _ -> null },
) {
    fun observe(sessionId: String, runId: String) = combine(
        traceFacts(sessionId, runId),
        runs.observe(sessionId).map { history -> history.firstOrNull { it.id == runId } }
            .distinctUntilChanged().map { run ->
                val reply = run?.reply?.let { message(it) }?.takeIf { it.role == ChatRole.Assistant }
                val input = reply?.let { precedingUser(sessionId, it.id) }?.takeIf { it.role == ChatRole.User }
                PetStoredTurn(reply, input, run?.state)
            },
    ) { facts, stored -> projectPetTaskTrace(facts, stored) }
        .flowOn(Dispatchers.IO)
        .catch {
            MineLog.w("Pets", "无法读取桌宠任务记录", it)
            emit(PetTaskTrace(emptyList(), error = "无法读取任务记录"))
        }

    private fun traceFacts(sessionId: String, runId: String) = flow {
        val retained = mutableListOf<PetTraceFact>()
        val inputs = mutableSetOf<String>()
        var first = true
        logs.observe(sessionId).collect { batch ->
            val before = retained.size
            for (entry in batch) {
                if (entry.event.field("runId") != runId) continue
                val inputId = when {
                    entry.event.type == "message/committed" && entry.event.field("role") == "User" -> entry.event.field("messageId")
                    else -> entry.event.field("userMessageId")
                }
                if (inputId != null && inputId !in inputs) {
                    message(inputId)?.takeIf { it.role == ChatRole.User }?.let {
                        retained += PetTraceFact.Stored(it)
                        inputs += inputId
                    }
                }
                readFact(sessionId, entry)?.let(retained::add)
            }
            if (first || retained.size != before) emit(retained.toList())
            first = false
        }
    }

    private suspend fun readFact(sessionId: String, entry: IndexedSessionEvent): PetTraceFact? {
        val event = entry.event
        val scope = event.field("replyId")
        val tool = event.field("callId")?.let { PetTraceToolId(scope, event.field("flowTaskId"), event.field("step"), it) }
        fun body() = logs.detail(sessionId, entry) ?: event
        return when (event.type) {
            SessionEventTypes.ASSISTANT_MESSAGE -> (body().field("text") ?: event.field("preview"))
                ?.takeIf { it.isNotBlank() }?.let { PetTraceFact.Narration(event.seq, scope, it) }
            SessionEventTypes.TOOL_CALL -> tool?.let {
                PetTraceFact.Call(event.seq, it, event.field("name").orEmpty())
            }
            SessionEventTypes.TOOL_RESULT -> tool?.let {
                val truncated = event.field("truncated") == "true"
                val text = if (truncated) "" else summarizePetTool(body().field("text").orEmpty())
                PetTraceFact.Result(it, PetToolResult(text, event.field("isError")?.toBooleanStrictOrNull()), truncated)
            }
            "message/committed" -> event.field("messageId")?.takeIf { event.field("role") == "Assistant" }
                ?.let { message(it) }?.let(PetTraceFact::Stored)
            "run/end" -> body().field("error")?.takeIf { it.isNotBlank() }?.let(PetTraceFact::Failure)
            else -> null
        }
    }
}

internal data class PetTraceToolId(val reply: String?, val node: String?, val step: String?, val call: String)
internal data class PetStoredTurn(val reply: ChatMessage?, val input: ChatMessage?, val state: String? = null)

internal sealed interface PetTraceFact {
    data class Stored(val message: ChatMessage) : PetTraceFact
    data class Narration(val seq: Long, val reply: String?, val text: String) : PetTraceFact
    data class Call(val seq: Long, val id: PetTraceToolId, val name: String) : PetTraceFact
    data class Result(val id: PetTraceToolId, val result: PetToolResult, val truncated: Boolean) : PetTraceFact
    data class Failure(val reason: String) : PetTraceFact
}

internal fun projectPetTaskTrace(facts: List<PetTraceFact>, fallback: PetStoredTurn): PetTaskTrace {
    val narrations = facts.filterIsInstance<PetTraceFact.Narration>().mapNotNull { it.reply }.toSet()
    val calls = facts.filterIsInstance<PetTraceFact.Call>()
    val loggedTools = calls.map { it.id.reply to it.id.call }.toSet()
    val results = facts.filterIsInstance<PetTraceFact.Result>().associateBy { it.id }
    val replies = facts.filterIsInstance<PetTraceFact.Stored>().map { it.message }
        .plus(listOfNotNull(fallback.reply)).filter { it.role == ChatRole.Assistant }.associateBy { it.id }
    val displayedMessages = mutableSetOf<String>()
    val displayedCalls = mutableSetOf<PetTraceToolId>()
    val rows = buildList {
        fun addStored(message: ChatMessage) {
            if (!displayedMessages.add(message.id)) return
            if (message.role == ChatRole.User) {
                petInputText(message).takeIf(String::isNotBlank)?.let {
                    add(PetTraceRow.Message("user:${message.id}", ChatRole.User, it))
                }
                return
            }
            message.parts.forEachIndexed { index, part ->
                val key = "reply:${message.id}:$index"
                when (part) {
                    is ChatMessagePart.Text -> if (message.id !in narrations && part.content.isNotBlank()) {
                        add(PetTraceRow.Message(key, ChatRole.Assistant, part.content))
                    }
                    is ChatMessagePart.Tool -> {
                        val recorded = part.toolCallId?.let { (message.id to it) in loggedTools || (null to it) in loggedTools }
                        if (recorded != true) {
                            add(PetTraceRow.Tool(key, part.name,
                                PetToolResult(summarizePetTool(part.content)).takeUnless { part.running }))
                        }
                    }
                    else -> Unit
                }
            }
        }
        if (facts.none { it is PetTraceFact.Stored && it.message.role == ChatRole.User }) {
            fallback.input?.let(::addStored)
        }
        for (fact in facts) when (fact) {
            is PetTraceFact.Stored -> addStored(fact.message)
            is PetTraceFact.Narration -> add(PetTraceRow.Message("text:${fact.seq}", ChatRole.Assistant, fact.text))
            is PetTraceFact.Call -> if (displayedCalls.add(fact.id)) {
                val saved = results[fact.id]
                val result = when {
                    saved == null -> null
                    !saved.truncated -> saved.result
                    else -> {
                        val body = replies[fact.id.reply]?.parts?.filterIsInstance<ChatMessagePart.Tool>()
                            ?.firstOrNull { it.toolCallId == fact.id.call }?.content
                        saved.result.copy(text = body?.let(::summarizePetTool).orEmpty().ifEmpty { "结果摘要未保留" })
                    }
                }
                add(PetTraceRow.Tool("tool:${fact.seq}", fact.name, result))
            }
            else -> Unit
        }
        fallback.reply?.let(::addStored)
    }
    return PetTaskTrace(rows, fallback.state, facts.filterIsInstance<PetTraceFact.Failure>().lastOrNull()?.reason)
}

private fun petInputText(message: ChatMessage) = message.parts.mapNotNull { part ->
    when (part) {
        is ChatMessagePart.Text -> part.content
        is ChatMessagePart.Image -> "图片附件"
        is ChatMessagePart.Document -> part.fileName
        else -> null
    }
}.joinToString("\n")

private fun summarizePetTool(text: String): String =
    if (text.length <= ToolSummaryCharacters) text else text.take(ToolSummaryCharacters) + "…"

private const val ToolSummaryCharacters = 280
