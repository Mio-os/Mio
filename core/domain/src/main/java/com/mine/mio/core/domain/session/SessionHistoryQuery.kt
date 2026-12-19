package com.mine.mio.core.domain.session

import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.session.SessionEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.runningReduce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class HistoryLine(val key: String, val event: SessionEvent, val index: IndexedSessionEvent? = null, val message: HistoryMessage? = null)
data class TraceRawEvent(val key: String, val type: String, val ts: Long, val json: String)
data class TraceInspection(
    val requestSnapshot: String? = null,
    val promptSnapshot: String? = null,
    val messageBody: String? = null,
    val toolArguments: String? = null,
    val toolResult: String? = null,
    val errorDetail: String? = null,
    val rawEvents: List<TraceRawEvent> = emptyList(),
)
data class RunMetrics(val id: String, val state: String?, val time: Long, val total: SessionMetrics,
    val started: Boolean, val steps: Map<String, SessionMetrics>, val transitions: Map<String, StepTransition>)
data class HistoryPage(val rows: List<HistoryLine>, val stats: SessionMetrics, val runs: List<RunMetrics>, val complete: Boolean = true) {
    private val records = traceRecords(rows, includeRuntime = true, complete = complete)
    val trace = records.filterNot { it.actor == TraceActor.Runtime }

    fun findRecord(key: String): TraceRecord? = trace.find { it.key == key } ?: records.find { it.key == key }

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
        if (tail.isNotEmpty()) emit(HistoryPage(tail, SessionMetrics(emptyList()), emptyList(), complete = false))
        emitAll(fullHistory(id))
    }.flowOn(Dispatchers.Default)

    private fun fullHistory(id: String) = combine(
        logs.observe(id)
            .runningReduce { acc, batch -> (acc + batch).distinctBy { it.offset to it.event.seq } }
            .onStart { emit(emptyList()) },
        messages.observe(id),
        runs.observe(id),
        sessions.observeById(id).map { it?.createdAt }.distinctUntilChanged().onStart { emit(null) },
    ) { entries, stored, kernel, created -> projectHistory(id, entries, stored, kernel, created) }.flowOn(Dispatchers.Default)

    suspend fun inspect(id: String, record: TraceRecord): TraceInspection = withContext(Dispatchers.IO) {
        val lines = record.allEvents.distinctBy { it.key }
        val resolved = lines.map { row -> row to (row.index?.let { logs.detail(id, it) } ?: row.event) }
        val rawEvents = resolved.map { (row, event) ->
            TraceRawEvent(row.key, event.type, event.ts, encodeEventJson(id, row, event))
        }
        val requestHash = resolved.firstOrNull { (_, e) -> e.type == "request/start" }?.second?.field("hash")
        val promptHash = resolved.firstOrNull { (_, e) -> e.type == "prompt/assembled" }?.second?.field("hash")
        val requestSnapshot = requestHash?.let { logs.promptSnapshot(it) ?: "请求快照缺失" }
        val promptSnapshot = promptHash?.takeIf { it != requestHash }?.let { logs.promptSnapshot(it) ?: "提示词快照缺失" }
        val toolCallEvent = resolved.firstOrNull { (_, e) -> e.type == "tool/call" }?.second
        val toolArguments = toolCallEvent?.field("arguments")?.takeIf { it.isNotBlank() }
        val toolResultEvent = resolved.firstOrNull { (_, e) -> e.type == "tool/result" }?.second
        val toolResult = toolResultEvent?.let { event ->
            val callId = event.field("callId")
            if (callId != null && event.field("truncated") == "true") {
                event.field("replyId")?.let { reply ->
                    bodies.messageVersion(reply)?.parts?.filterIsInstance<ChatMessagePart.Tool>()
                        ?.find { it.toolCallId == callId }?.content
                } ?: "完整工具结果缺失"
            } else {
                event.field("text")?.takeIf { it.isNotEmpty() }
            }
        }
        val messageBody = resolveMessageBody(resolved)
        val errorDetail = resolved.mapNotNull { (_, e) -> e.field("error")?.takeIf { it.isNotBlank() } }.lastOrNull()
        TraceInspection(
            requestSnapshot = requestSnapshot,
            promptSnapshot = promptSnapshot,
            messageBody = messageBody,
            toolArguments = toolArguments,
            toolResult = toolResult,
            errorDetail = errorDetail,
            rawEvents = rawEvents,
        )
    }

    private suspend fun resolveMessageBody(resolved: List<Pair<HistoryLine, SessionEvent>>): String? {
        resolved.firstOrNull { (_, e) -> e.type == "assistant/message" }?.second?.field("text")
            ?.takeIf { it.isNotEmpty() }?.let { return it }
        val stored = resolved.firstOrNull { (_, e) -> e.isStoredMessage() } ?: return null
        val messageId = stored.first.message?.id ?: stored.second.field("messageId") ?: return null
        val message = bodies.messageVersion(messageId) ?: return null
        return message.parts.mapNotNull { part ->
            when (part) {
                is ChatMessagePart.Text -> part.content
                is ChatMessagePart.Thinking -> part.content
                is ChatMessagePart.Tool -> part.name + "\n" + part.content
                is ChatMessagePart.NativeState -> null
                else -> part.toString()
            }
        }.joinToString("\n\n").takeIf { it.isNotEmpty() }
    }

    private fun encodeEventJson(id: String, row: HistoryLine, event: SessionEvent): String =
        if (row.index != null) pretty.encodeToString(SessionEvent.serializer(), event)
        else pretty.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("type", event.type); put("ts", event.ts); put("sessionId", id)
            event.payload.forEach { (k, v) -> put(k, v) }
        })

    suspend fun detail(id: String, row: HistoryLine): String = withContext(Dispatchers.IO) {
        val event = row.index?.let { logs.detail(id, it) } ?: row.event
        val original = encodeEventJson(id, row, event)
        val messageId = if (event.isStoredMessage()) row.message?.id ?: event.field("messageId") else null
        val message = messageId?.let { bodies.messageVersion(it) }
        val callId = event.field("callId")
        val body = when {
            callId != null && event.field("truncated") == "true" -> event.field("replyId")?.let { reply ->
                bodies.messageVersion(reply)?.parts?.filterIsInstance<ChatMessagePart.Tool>()?.find { it.toolCallId == callId }?.content
            } ?: "完整工具结果缺失"
            message != null -> message.parts.mapNotNull { part -> when (part) {
                is ChatMessagePart.Text -> part.content
                is ChatMessagePart.Thinking -> part.content
                is ChatMessagePart.Tool -> part.name + "\n" + part.content
                is ChatMessagePart.NativeState -> null
                else -> part.toString()
            } }.joinToString("\n")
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
        RunMetrics(run, end?.field("status") ?: rec?.state, group.firstOrNull()?.ts ?: rec!!.time, SessionMetrics(group),
            group.any { it.type == "run/start" } || (group.none { it.type == "run/queued" } && rec?.state in setOf("running","completed","failed","interrupted")),
            group.filter { it.stepKey() != null }.groupBy { it.stepKey()!! }.mapValues { SessionMetrics(it.value) }, transitions(group))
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
    return HistoryPage(rows, SessionMetrics(events), summaries)
}
