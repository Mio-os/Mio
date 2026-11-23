package com.mine.mio.core.session

import com.mine.mio.core.domain.session.SessionLogSink
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.session.SessionEvent
import com.mine.mio.core.model.session.SessionEventDraft
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

// SessionLogSink 的 JSONL 实现：单写者顺序落盘，行序即事实序；任何失败静默降级，不拖累生成。
class JsonlSessionLog(
    private val root: File,
    private val scope: CoroutineScope,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) : SessionLogSink {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private sealed interface LogOp {
        data class Append(val draft: SessionEventDraft) : LogOp
        data class Delete(val sessionId: String) : LogOp
    }

    private val queue = Channel<LogOp>(Channel.UNLIMITED)
    private val files = ConcurrentHashMap<String, SessionFile>()

    init {
        root.mkdirs()
        scope.launch { drain() }
    }

    override fun append(draft: SessionEventDraft) {
        val r = queue.trySend(LogOp.Append(draft))
        if (r.isFailure) MineLog.w(TAG, "事件入队失败（日志已关闭？）：${draft.type}")
    }

    override fun deleteSession(sessionId: String) {
        if (sessionId.isBlank()) return
        val r = queue.trySend(LogOp.Delete(sessionId))
        if (r.isFailure) {
            runCatching { removeSessionFiles(sessionId) }
        }
    }

    override fun flush() {
        files.values.forEach { runCatching { it.writer.flush() } }
    }

    // 关闭队列并刷盘；之后 append 静默丢弃
    fun close() {
        queue.close() // 已入队记录由 drain 写完后统一关闭
    }

    private suspend fun drain() {
        try {
            for (op in queue) {
                when (op) {
                    is LogOp.Append -> runCatching { writeOne(op.draft) }
                        .onFailure { MineLog.w(TAG, "事件落盘失败：${op.draft.type} · ${it.message}") }
                    is LogOp.Delete -> runCatching { removeSessionFiles(op.sessionId) }
                        .onFailure { MineLog.w(TAG, "删除会话日志失败：${op.sessionId} · ${it.message}") }
                }
            }
        } catch (t: Throwable) {
            MineLog.w(TAG, "事件日志消费者退出：${t.message}")
        } finally {
            files.values.forEach { runCatching { it.writer.close() } }
            files.clear()
        }
    }

    private fun removeSessionFiles(sessionId: String) {
        synchronized(SessionLogChanges) {
            files.remove(sessionId)?.let { sf -> runCatching { sf.writer.close() } }
            val active = File(root, "$sessionId.jsonl")
            (segments(sessionId) + active).forEach { file ->
                if (file.exists()) runCatching { file.delete() }
            }
            SessionLogChanges.changed(active)
        }
    }

    private fun writeOne(draft: SessionEventDraft) {
        val file = fileFor(draft.sessionId)
        val event = SessionEvent(
            seq = file.nextSeq++,
            ts = draft.occurredAt,
            sessionId = draft.sessionId,
            type = draft.type,
            payload = draft.payload,
        )
        file.writer.write(json.encodeToString(SessionEvent.serializer(), event))
        file.writer.write("\n")
        file.writer.flush()
        if (file.file.length() >= maxBytes) synchronized(SessionLogChanges) { rotate(draft.sessionId, file) }
        SessionLogChanges.changed(file.file)
    }

    private fun fileFor(sessionId: String): SessionFile = files.computeIfAbsent(sessionId) {
        val f = File(root, "$sessionId.jsonl")
        SessionFile(f, writerFor(f), lastSeq(sessionId))
    }

    private fun writerFor(f: File): BufferedWriter =
        BufferedWriter(OutputStreamWriter(FileOutputStream(f, true), Charsets.UTF_8))

    private fun rotate(sessionId: String, current: SessionFile) {
        runCatching {
            current.writer.close()
            val segs = segments(sessionId)
            val next = (segs.mapNotNull { segNo(sessionId, it) }.maxOrNull() ?: 0) + 1
            current.file.renameTo(File(root, "$sessionId.$next.jsonl"))
        }
        val fresh = File(root, "$sessionId.jsonl")
        // 滚动不重置 seq：读取端靠 seq 判空洞，重置会被当成新会话
        files[sessionId] = SessionFile(fresh, writerFor(fresh), current.nextSeq)
    }

    private fun segments(sessionId: String): List<File> = root.listFiles { f ->
        f.isFile && f.name.startsWith("$sessionId.") && f.name.endsWith(".jsonl")
    }?.toList() ?: emptyList()

    private fun segNo(sessionId: String, f: File): Int? =
        f.name.removePrefix("$sessionId.").removeSuffix(".jsonl").toIntOrNull()

    // 取该会话所有段里最后一条可解析事件的 seq + 1；全空/全坏返回 0
    private fun lastSeq(sessionId: String): Long {
        val all = (segments(sessionId) + File(root, "$sessionId.jsonl")).filter { it.exists() }
        return all.maxOfOrNull { lastSeqIn(it) } ?: 0L
    }

    // 从文件尾读最后一条可解析事件的 seq；空/全坏返回 0
    private fun lastSeqIn(file: File): Long {
        if (file.length() == 0L) return 0L
        return runCatching {
            val tail = file.length().coerceAtMost(TAIL_BYTES)
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(file.length() - tail)
                val buf = ByteArray(tail.toInt())
                raf.readFully(buf)
                String(buf, Charsets.UTF_8)
                    .lineSequence()
                    .filter { it.isNotBlank() }
                    // 坏行不能让续号退回 0：逐行回退找最后一条可解析行
                    .lastOrNull { line ->
                        runCatching { json.decodeFromString(SessionEvent.serializer(), line) }.isSuccess
                    }
                    ?.let { line ->
                        json.decodeFromString(SessionEvent.serializer(), line).seq + 1
                    } ?: if (tail == file.length()) 0L else file.bufferedReader().useLines { lines ->
                        lines.mapNotNull { runCatching { json.decodeFromString(SessionEvent.serializer(), it).seq + 1 }.getOrNull() }
                            .lastOrNull() ?: 0L
                    }
            }
        }.getOrDefault(0L)
    }

    private class SessionFile(
        val file: File,
        val writer: BufferedWriter,
        var nextSeq: Long,
    )

    private companion object {
        const val TAG = "SessionLog"
        const val TAIL_BYTES = 64L * 1024
        const val DEFAULT_MAX_BYTES = 16L * 1024 * 1024
    }
}