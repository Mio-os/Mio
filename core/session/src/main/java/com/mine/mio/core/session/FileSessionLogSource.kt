package com.mine.mio.core.session

import com.mine.mio.core.domain.session.SessionLogSource
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.session.SessionEvent
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

// SessionLogSource 的文件实现：读 <sessionId>.jsonl（含滚动旧段，按 seq 归并）；坏行跳过不抛。
class FileSessionLogSource(private val root: File) : SessionLogSource {

    private val json = Json { ignoreUnknownKeys = true }

    private val index = SessionLogIndex(root, json)
    override fun observe(sessionId: String) = index.observe(sessionId)
    override fun pageBefore(sessionId: String, before: com.mine.mio.core.domain.session.IndexedSessionEvent?, limit: Int) =
        index.pageBefore(sessionId, before, limit)
    override fun detail(sessionId: String, entry: com.mine.mio.core.domain.session.IndexedSessionEvent) = index.detail(sessionId, entry)

    private val snapshots = PromptSnapshotStore(root)

    override fun read(sessionId: String): List<SessionEvent> {
        val segments = root.listFiles { f ->
            f.isFile && (f.name == "$sessionId.jsonl" ||
                (f.name.startsWith("$sessionId.") && f.name.endsWith(".jsonl")))
        }?.toList() ?: emptyList()
        return segments.flatMap { parse(it) }.sortedBy { it.seq }
    }

    override fun promptSnapshot(hash: String): String? = snapshots.get(hash)

    private fun parse(file: File): List<SessionEvent> = buildList {
        runCatching {
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    if (line.isBlank()) return@forEach
                    // best-effort: 跳过单条损坏的 JSONL 日志行，不中断其余历史事件读取
                    runCatching { json.decodeFromString(SessionEvent.serializer(), line) }
                        .onSuccess { add(it) }
                }
            }
        }
    }
}

// prompt 快照唯一编码器：List<PromptMessage> → 稳定 JSON 文本（同一批消息逐字节一致，重放判据）。
object PromptCodec {

    fun encode(messages: List<PromptMessage>): String =
        buildJsonArray { messages.forEach { add(message(it)) } }.toString()

    private fun message(m: PromptMessage): JsonObject = buildJsonObject {
        put("role", m.role)
        putJsonArray("texts") { m.texts.forEach { add(it) } }
        put("images", m.images.size)
        if (m.videos.isNotEmpty()) put("videos", m.videos.size)
        putJsonArray("toolCalls") {
            m.toolCalls.forEach { call ->
                addJsonObject {
                    put("id", call.id)
                    put("name", call.name)
                    put("arguments", call.arguments.toString())
                }
            }
        }
        put("toolCallId", m.toolCallId)
        put("toolName", m.toolName)
        put("blockOrder", m.blockOrder.joinToString(",") { it.name })
        put("nativeBlocks", m.nativeBlocks.size)
    }
}

/** endExclusive 可取活动段长度或旧页首行偏移。仅交付换行已提交的 UTF-8 行。 */
internal fun readLinesBackwards(input: FileInputStream, endExclusive: Long, accept: (Long, ByteArray) -> Boolean) {
    val channel = input.channel
    val buffer = ByteArray(8192)
    val reversed = ByteArrayOutputStream()
    var position = endExclusive
    var hasEnd = false
    fun deliver(offset: Long): Boolean {
        if (reversed.size() == 0) return true
        val line = reversed.toByteArray().also { it.reverse() }
        reversed.reset()
        return accept(offset, line)
    }
    while (position > 0) {
        val count = minOf(position, buffer.size.toLong()).toInt()
        position -= count
        channel.position(position)
        val window = ByteBuffer.wrap(buffer, 0, count)
        while (window.hasRemaining()) if (channel.read(window) < 0) return
        for (i in count - 1 downTo 0) {
            if (buffer[i] == 10.toByte()) {
                if (hasEnd && !deliver(position + i + 1)) return
                hasEnd = true
            } else if (hasEnd) reversed.write(buffer[i].toInt())
        }
    }
    if (hasEnd) deliver(0)
}
