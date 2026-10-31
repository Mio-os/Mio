package com.mine.minechat.core.session

import com.mine.minechat.core.domain.session.SessionLogSink
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.session.SessionEvent
import com.mine.minechat.core.model.session.SessionEventDraft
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

/**
 * `SessionLogSink` 的 JSONL 实现：**单写者 + 顺序落盘**。
 *
 * 形状照 `SelectionWriter` 先例：调用方只入队，`seq`/`ts` 与文件句柄全由唯一消费者持有
 * ⇒ **行序 = 事实序**，无需调用方协调。
 *
 * 失败语义（方案 D2/D6）：入队失败静默丢弃并记一行 W；消费循环自身异常则记日志后退出，
 * 后续事件自动丢弃——**日志系统永不把生成拖下水**。
 *
 * 调度器由调用方给的 [scope] 决定（生产传 `Dispatchers.IO`，单测传 `Dispatchers.Unconfined`
 * 以获得确定性）——本类不硬编码线程，否则单测只能靠轮询等异步，必然偶发。
 *
 * 文件布局见 `design/功能/Agent运行时/方案.md` §3。
 */
class JsonlSessionLog(
    private val root: File,
    private val scope: CoroutineScope,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) : SessionLogSink {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val queue = Channel<SessionEventDraft>(Channel.UNLIMITED)
    private val files = ConcurrentHashMap<String, SessionFile>()

    init {
        root.mkdirs()
        scope.launch { drain() }
    }

    override fun append(draft: SessionEventDraft) {
        val r = queue.trySend(draft)
        if (r.isFailure) MineLog.w(TAG, "事件入队失败（日志已关闭？）：${draft.type}")
    }

    override fun flush() {
        files.values.forEach { runCatching { it.writer.flush() } }
    }

    /** 关闭队列并刷盘；之后 [append] 静默丢弃。 */
    fun close() {
        queue.close()
        files.values.forEach { runCatching { it.writer.close() } }
        files.clear()
    }

    private suspend fun drain() {
        try {
            for (draft in queue) {
                runCatching { writeOne(draft) }
                    .onFailure { MineLog.w(TAG, "事件落盘失败：${draft.type} · ${it.message}") }
            }
        } catch (t: Throwable) {
            MineLog.w(TAG, "事件日志消费者退出：${t.message}")
        } finally {
            files.values.forEach { runCatching { it.writer.close() } }
            files.clear()
        }
    }

    private fun writeOne(draft: SessionEventDraft) {
        val file = fileFor(draft.sessionId)
        val event = SessionEvent(
            seq = file.nextSeq++,
            ts = System.currentTimeMillis(),
            sessionId = draft.sessionId,
            type = draft.type,
            payload = draft.payload,
        )
        file.writer.write(json.encodeToString(SessionEvent.serializer(), event))
        file.writer.write("\n")
        file.writer.flush()
        if (file.file.length() >= maxBytes) rotate(draft.sessionId, file)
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

    /** 取该会话所有段里最后一条**可解析**事件的 seq + 1；全空/全坏返回 0。 */
    private fun lastSeq(sessionId: String): Long {
        val all = (segments(sessionId) + File(root, "$sessionId.jsonl")).filter { it.exists() }
        return all.maxOfOrNull { lastSeqIn(it) } ?: 0L
    }

    /** 从文件尾读最后一条可解析事件的 seq；空 / 全坏返回 0。 */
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
                    // 坏行（半行/编辑损坏）不能让续号退回 0：逐行回退找最后一条可解析的
                    .lastOrNull { line ->
                        runCatching { json.decodeFromString(SessionEvent.serializer(), line) }.isSuccess
                    }
                    ?.let { line ->
                        json.decodeFromString(SessionEvent.serializer(), line).seq + 1
                    } ?: 0L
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