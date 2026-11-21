package com.mine.minechat.core.network.debug

import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.util.concurrent.atomic.AtomicBoolean

// 流式回写间隔：SSE 每秒几十个 chunk，250ms 合并一次回写
internal const val ResponseFlushIntervalMs = 250L

// 响应体是否为可读文本（决定是否采集正文）；二进制不采集连 tee 都不包，缺 Content-Type 按文本采
internal fun isTextualContentType(contentType: String?): Boolean {
    if (contentType == null) return true
    val mime = contentType.substringBefore(';').trim().lowercase()
    return mime.startsWith("text/") ||
        mime == "application/json" ||
        mime.endsWith("+json") ||
        mime == "application/x-ndjson" ||
        mime == "application/jsonl" ||
        mime == "application/x-www-form-urlencoded" ||
        mime == "application/xml" ||
        mime.endsWith("+xml")
}

// UTF-8 安全前缀长度：回退读边界切断的多字节字符（最多回看 3 字节），保证不劈半个字符
internal fun safeUtf8PrefixLength(bytes: ByteArray, size: Int): Int {
    var i = size - 1
    var continuation = 0
    while (i >= 0 && continuation < 3) {
        val c = bytes[i].toInt() and 0xFF
        if (c and 0xC0 == 0x80) { // 续字节：继续往前找首字节
            continuation++
            i--
            continue
        }
        val need = when {
            c and 0x80 == 0x00 -> 1
            c and 0xE0 == 0xC0 -> 2
            c and 0xF0 == 0xE0 -> 3
            c and 0xF8 == 0xF0 -> 4
            else -> 1 // 非法首字节按 1 处理，交给 String 解码成替换符
        }
        return if (size - i < need) i else size
    }
    return size
}

// 响应体三通管：把下游读到的字节顺手抄进缓冲（不额外读、不阻塞、不改时序），边收边按间隔回写，收口时定稿
internal class CapturingResponseBody(
    private val delegate: ResponseBody,
    private val maxChars: Int,
    private val onProgress: (text: String, bytes: Long, truncated: Boolean, done: Boolean) -> Unit,
) : ResponseBody() {

    private val text = StringBuilder()
    private var bytes = 0L
    private var truncated = false
    private var carry: ByteArray = EMPTY_BYTES
    private var lastFlushAt = 0L
    private val finished = AtomicBoolean(false)

    override fun contentType() = delegate.contentType()

    override fun contentLength() = delegate.contentLength()

    override fun source(): BufferedSource = source

    private val source: BufferedSource = object : ForwardingSource(delegate.source()) {
        // 中转缓冲：上游字节先落这里，再原样转给下游
        private val transit = Buffer()

        override fun read(sink: Buffer, byteCount: Long): Long {
            val read = super.read(transit, byteCount)
            if (read == -1L) {
                finish()
                return -1L
            }
            if (read > 0) {
                val bytes = transit.readByteArray()
                sink.write(bytes)
                tap(bytes)
            }
            return read
        }

        override fun close() {
            finish()
            super.close()
        }
    }.buffer()

    @Synchronized
    private fun tap(chunk: ByteArray) {
        bytes += chunk.size
        appendText(chunk)
        val now = System.currentTimeMillis()
        // 已截断（文本封顶）时不再周期回写，定稿时统一 emit
        if (!truncated && now - lastFlushAt >= ResponseFlushIntervalMs) {
            lastFlushAt = now
            emit(done = false)
        }
    }

    @Synchronized
    private fun appendText(chunk: ByteArray) {
        val room = maxChars - text.length
        if (room <= 0) {
            truncated = true
            return
        }
        val all = if (carry.isEmpty()) chunk else carry + chunk
        val safe = safeUtf8PrefixLength(all, all.size)
        if (safe > 0) {
            val decoded = String(all, 0, safe, Charsets.UTF_8)
            if (decoded.length <= room) {
                text.append(decoded)
            } else {
                text.append(decoded, 0, room)
                truncated = true
            }
        }
        carry = if (safe == all.size) EMPTY_BYTES else all.copyOfRange(safe, all.size)
    }

    @Synchronized
    private fun emit(done: Boolean) {
        onProgress(text.toString(), bytes, truncated, done)
    }

    // 收口（幂等）：EOF / close / 取消 / 异常都走到这里，半截响应同样落盘
    private fun finish() {
        if (!finished.compareAndSet(false, true)) return
        emit(done = true)
    }

    private companion object {
        val EMPTY_BYTES = ByteArray(0)
    }
}