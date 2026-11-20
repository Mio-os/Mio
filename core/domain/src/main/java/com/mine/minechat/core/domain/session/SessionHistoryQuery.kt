package com.mine.minechat.core.domain.session

import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.session.SessionEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningReduce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class HistoryLine(val key: String, val event: SessionEvent, val index: IndexedSessionEvent? = null, val message: HistoryMessage? = null)
data class RunMetrics(val id: String, val state: String?, val time: Long, val total: SessionMetrics,
    val started: Boolean, val steps: Map<String, SessionMetrics>, val transitions: Map<String, StepTransition>, val legacy: HistoryMessage?)
data class HistoryPage(val rows: List<HistoryLine>, val stats: SessionMetrics, val runs: List<RunMetrics>, val legacy: List<HistoryMessage>, val complete: Boolean = true) {
    private val records = traceRecords(rows, includeRuntime = true, complete = complete)
    val trace = records.filterNot { it.actor == TraceActor.Runtime }

    fun focusedTrace(run: String, step: String?) = records.filter {
        val event = it.line.event
        event.field("runId") == run && (step == null || event.stepKey() == step)
    }
}

class SessionHistoryQuery(private val logs: SessionLogSource, private val messages: HistoryMessages,
    private val runs: HistoryRuns, private val sessions: SessionRepository, private val bodies: MessageRepository) {
    suspend fun earlier(id: String, before: IndexedSessionEvent?) = withContext(Dispatchers.IO) {
        logs.pageBefore(id, before, 60).map { HistoryLine("event:${it.event.seq}", it.event, it) }
    }

    fun observe(id: String) = flow {
        val tail = earlier(id, null)
        if (tail.isNotEmpty()) emit(HistoryPage(tail, SessionMetrics(emptyList()), emptyList(), emptyList(), complete = false))
        emitAll(fullHistory(id))
    }.flowOn(Dispatchers.Default)

    private fun fullHistory(id: String) = combine(
        logs.observe(id).runningReduce { acc, batch -> acc + batch },
        messages.observe(id), runs.observe(id), sessions.observeById(id).map { it?.createdAt }.distinctUntilChanged(),
    ) { entries, stored, kernel, created -> projectHistory(id, entries, stored, kernel, created) }.flowOn(Dispatchers.Default)

    suspend fun detail(id: String, row: HistoryLine): String = withContext(Dispatchers.IO) {
        val event = row.index?.let { logs.detail(id, it) } ?: row.event
        val original = if (row.index != null) pretty.encodeToString(SessionEvent.serializer(), event)
        else pretty.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("type", event.type); put("ts", event.ts); put("sessionId", id)
            event.payload.forEach { (k, v) -> put(k, v) }
        })
        val messageId = if (event.isStoredMessage()) row.message?.id ?: event.field("messageId") else null
        val message = messageId?.let { bodies.messageVersion(it) }
        val callId = event.field("callId")
        val body = when {
            callId != null && event.field("truncated") == "true" -> event.field("replyId")?.let { reply ->
                bodies.messageVersion(reply)?.parts?.filterIsInstance<ChatMessagePart.Tool>()?.find { it.toolCallId == callId }?.content
            } ?: "完整工具结果缺失"
            message != null -> message.parts.joinToString("\n") { part -> when (part) {
                is ChatMessagePart.Text -> part.content
                is ChatMessagePart.Thinking -> part.content
                is ChatMessagePart.Tool -> part.name + "\n" + part.content
                else -> part.toString()
            } }
            else -> event.field("hash")?.let { logs.promptSnapshot(it) ?: "请求快照缺失" }
        }
        listOfNotNull(body?.takeIf(String::isNotEmpty), original.takeUnless { it == "{}" }).joinToString("\n\n").ifEmpty { "暂无" }
    }
    private val pretty = Json { prettyPrint = true }
}

internal fun projectHistory(id: String, entries: List<IndexedSessionEvent>, stored: List<HistoryMessage>,
    kernel: List<HistoryRun>, created: Long?): HistoryPage {
    val events = entries.map { it.event }
    val byRun = events.filter { it.field("runId") != null }.groupBy { it.field("runId")!! }
    val records = kernel.associateBy { it.id }
    val messages = stored.associateBy { it.id }
    val summaries = (byRun.keys + records.keys).map { run ->
        val group = byRun[run].orEmpty()
        val rec = records[run]
        val end = group.lastOrNull { it.type == "run/end" || it.type == "run/recovered" }
        val legacy = rec?.reply?.let(messages::get)?.takeIf { group.none { it.type.startsWith("request/") } }
        RunMetrics(run, end?.field("status") ?: rec?.state, group.firstOrNull()?.ts ?: rec!!.time, SessionMetrics(group),
            group.any { it.type == "run/start" } || (group.none { it.type == "run/queued" } && rec?.state in setOf("running","completed","failed","interrupted")),
            group.filter { it.stepKey() != null }.groupBy { it.stepKey()!! }.mapValues { SessionMetrics(it.value) }, transitions(group), legacy)
    }.sortedByDescending { it.time }
    val recorded = entries.map { entry ->
        val event = entry.event
        val message = if (event.type == "message/committed") messages[event.field("messageId")] else null
        HistoryLine("event:${event.seq}", event, entry, message)
    }
    val facts = mutableListOf<HistoryLine>()
    fun add(key: String, time: Long, type: String, data: JsonObject, msg: HistoryMessage? = null) {
        facts += HistoryLine(key, SessionEvent(-1, time, id, type, data), message = msg)
    }
    created?.let { add("session", it, "session/created", buildJsonObject { put("sessionId", id) }) }
    val committed = events.filter { it.type == "message/committed" }.mapNotNull { it.field("messageId") }.toSet()
    val runByReply = kernel.mapNotNull { run -> run.reply?.let { it to run.id } }.toMap()
    stored.filterNot { it.id in committed }.forEach { msg ->
        add("msg:${msg.id}", msg.ended ?: msg.time, "message/stored", buildJsonObject {
            put("messageId", msg.id); put("role", msg.role); put("createdAt", msg.time); put("finishedAt", msg.ended)
            runByReply[msg.id]?.let { put("runId", it) }
            put("input", msg.input); put("output", msg.output); put("requests", msg.requests)
            put("modelMs", msg.modelMs); put("toolMs", msg.toolMs)
        }, msg)
    }
    kernel.filter { rec -> byRun[rec.id].orEmpty().none { it.type.startsWith("run/") } }.forEach { rec ->
        add("run:${rec.id}", rec.time, "run/record", buildJsonObject {
            put("runId", rec.id); put("status", rec.state); put("source", rec.source); put("messageId", rec.reply)
        })
    }
    val linkedReplies = summaries.mapNotNull { it.legacy?.id }.toSet() + byRun.values.flatMap { group ->
        if (group.none { it.type == "request/start" }) emptyList()
        else group.mapNotNull { it.field("replyId") } + group.filter { it.type == "message/committed" }.mapNotNull { it.field("messageId") }
    }
    // JSONL 的 seq 是事实序。消息和内核旧记录只有墙钟，插入时间线时保留原事件先后。
    val orderedFacts = facts.sortedBy { it.event.ts }
    val rows = buildList {
        var pos = 0
        for (line in recorded) {
            while (pos < orderedFacts.size && orderedFacts[pos].event.ts <= line.event.ts) add(orderedFacts[pos++])
            add(line)
        }
        addAll(orderedFacts.subList(pos, orderedFacts.size))
    }
    return HistoryPage(rows, SessionMetrics(events),
        summaries, stored.filter { it.id !in linkedReplies && (it.input != null || it.requests != null) })
}
