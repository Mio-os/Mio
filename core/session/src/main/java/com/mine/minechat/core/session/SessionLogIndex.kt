package com.mine.minechat.core.session

import com.mine.minechat.core.domain.session.IndexedSessionEvent
import com.mine.minechat.core.domain.session.field
import com.mine.minechat.core.model.session.SessionEvent
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 仅打开的会话持有通知槽。先订阅再从游标追读，合并通知也不丢记录。 */
internal object SessionLogChanges {
    private data class Watch(val revision: MutableStateFlow<Long>, var users: Int = 0)
    private val watches = mutableMapOf<File, Watch>()
    @Synchronized fun changed(file: File) { watches[file]?.revision?.let { it.value++ } }
    fun revisions(file: File) = flow {
        val watch = synchronized(this@SessionLogChanges) {
            watches.getOrPut(file) { Watch(MutableStateFlow(0L)) }.also { it.users++ }
        }
        try { watch.revision.collect { emit(it) } }
        finally { synchronized(this@SessionLogChanges) { if (--watch.users == 0) watches.remove(file) } }
    }
}

internal class SessionLogIndex(private val root: File, private val json: Json) {
    private data class Segment(val number: Int, val stream: FileInputStream, val length: Long, val sealed: Boolean)
    private fun open(id: String, from: Int, reverse: Boolean = false): Segment? = synchronized(SessionLogChanges) {
        val numbers = root.list().orEmpty().mapNotNull { name ->
            if (!name.startsWith("$id.") || !name.endsWith(".jsonl")) null
            else name.removePrefix("$id.").removeSuffix(".jsonl").toIntOrNull()
        }
        val active = (numbers.maxOrNull() ?: 0) + 1
        val available = if (File(root, "$id.jsonl").isFile) numbers + active else numbers
        val number = (if (reverse) available.filter { it <= from }.maxOrNull()
            else available.filter { it >= from }.minOrNull()) ?: return null
        val file = File(root, if (number == active) "$id.jsonl" else "$id.$number.jsonl")
        if (!file.isFile) return null
        val stream = FileInputStream(file)
        Segment(number, stream, stream.channel.size(), number != active)
    }

    fun observe(id: String): Flow<List<IndexedSessionEvent>> = flow {
        var number = 1
        var offset = 0L
        var first = true
        var highWater = -1L
        SessionLogChanges.revisions(File(root, "$id.jsonl")).collect {
            val batch = mutableListOf<IndexedSessionEvent>()
            while (true) {
                val segment = open(id, number) ?: break
                if (segment.number != number) { number = segment.number; offset = 0 }
                segment.stream.use { input ->
                    input.channel.position(offset)
                    val reader = input.buffered()
                    val line = ByteArrayOutputStream()
                    var position = offset
                    while (position < segment.length) {
                        val byte = reader.read()
                        if (byte < 0) break
                        position++
                        if (byte != 10) { line.write(byte); continue }
                        indexed(line.toString("UTF-8"), number, offset, line.size())?.let { entry ->
                            if (entry.event.seq > highWater) { batch.add(entry); highWater = entry.event.seq }
                        }
                        if (batch.size % 128 == 0) currentCoroutineContext().ensureActive()
                        line.reset()
                        offset = position
                    }
                }
                if (!segment.sealed) break
                number++
                offset = 0
            }
            if (first || batch.isNotEmpty()) emit(batch)
            first = false
        }
    }.flowOn(Dispatchers.IO)

    fun pageBefore(id: String, before: IndexedSessionEvent?, limit: Int): List<IndexedSessionEvent> {
        if (limit <= 0) return emptyList()
        val result = ArrayList<IndexedSessionEvent>(limit)
        var number = before?.segment ?: Int.MAX_VALUE
        var upperSeq = before?.event?.seq ?: Long.MAX_VALUE
        while (result.size < limit) {
            val segment = open(id, number, reverse = true) ?: break
            segment.stream.use { input ->
                val end = before?.takeIf { it.segment == segment.number }?.offset ?: segment.length
                readLinesBackwards(input, end) { offset, data ->
                    indexed(String(data, Charsets.UTF_8), segment.number, offset, data.size)?.let { entry ->
                        if (entry.event.seq < upperSeq) { result.add(entry); upperSeq = entry.event.seq }
                    }
                    result.size < limit
                }
            }
            number = segment.number - 1
        }
        return result.asReversed()
    }

    private fun indexed(line: String, segment: Int, offset: Long, bytes: Int) = decode(line)?.let { event ->
        val fields = event.payload.filterKeys { it in indexedFields }.toMutableMap()
        if (event.type == "assistant/message") event.field("text")?.take(100)?.let { fields["preview"] = JsonPrimitive(it) }
        val summary = JsonObject(fields)
        IndexedSessionEvent(event.copy(payload = summary), segment, offset, bytes)
    }

    fun detail(id: String, entry: IndexedSessionEvent): SessionEvent? {
        val segment = open(id, entry.segment) ?: return null
        return segment.stream.use { stream ->
            if (segment.number != entry.segment || segment.length - entry.offset < entry.bytes) return@use null
            stream.channel.position(entry.offset)
            val data = ByteArray(entry.bytes)
            java.io.DataInputStream(stream).readFully(data)
            decode(String(data, Charsets.UTF_8))?.takeIf { it.seq == entry.event.seq }
        }
    }
    private fun decode(line: String) = runCatching { json.decodeFromString(SessionEvent.serializer(), line) }.getOrNull()

    private companion object {
        val indexedFields = setOf("runId", "replyId", "messageId", "userMessageId", "flowTaskId", "compressionId", "role", "step", "attempt",
            "requestId", "callId", "name", "model", "modelWireId", "provider", "status", "reason", "source", "offsetMs",
            "startOffsetMs", "durationMs", "firstMs", "lastMs", "decodeMs", "input", "output", "cacheRead", "cacheWrite", "isError", "hash",
            "promptTokens", "completionTokens", "parentId", "truncated")
    }
}
