package com.mine.mio.core.network.debug

import com.mine.mio.core.model.ResponseBodyStatus
import kotlinx.coroutines.CancellationException
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.util.concurrent.atomic.AtomicBoolean

// 流式回写间隔：SSE 每秒几十个 chunk，250ms 合并一次回写
internal const val ResponseFlushIntervalMs = 250L
private const val ErrorChainMaxChars = 2048

// 响应体元数据与正文进度快照：captureBody = false 时 text 恒为 null，仍记录字节、末包时刻与终态。
internal data class ResponseBodyProgress(
    val text: String?,
    val bytes: Long,
    val truncated: Boolean,
    val done: Boolean,
    val status: ResponseBodyStatus,
    val error: String? = null,
    val lastByteAt: Long? = null,
    val cancelSource: String? = null,
)

// 响应体是否为可读文本（决定是否采集正文与观察元数据）；二进制不采集连 tee 都不包，缺 Content-Type 按文本采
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

// 有界异常原因链：保留完整 Caused by 链，避免只剩最外层 message。
internal fun formatThrowableChain(error: Throwable, maxChars: Int = ErrorChainMaxChars): String {
    val sb = StringBuilder()
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 12) {
        if (depth > 0) sb.append(" <- Caused by: ")
        sb.append(current.javaClass.simpleName)
        current.message?.takeIf { it.isNotBlank() }?.let { sb.append(": ").append(it) }
        if (sb.length >= maxChars) return sb.substring(0, maxChars)
        current = current.cause
        depth++
    }
    return sb.toString()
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

// 响应体三通管：captureBody=true 时顺手抄正文，false 时零抄正文仅观察字节/末包时刻/终态与读异常。
// 终态由 AtomicBoolean 保证一次提交，close() 永不覆盖先前的 FAILED / CANCELLED。
internal class CapturingResponseBody(
    private val delegate: ResponseBody,
    private val maxChars: Int,
    private val captureBody: Boolean = true,
    private val isCallCanceled: () -> Boolean = { false },
    private val onProgress: (ResponseBodyProgress) -> Unit,
) : ResponseBody() {

    private val text = StringBuilder()
    private var bytes = 0L
    private var truncated = false
    private var carry: ByteArray = EMPTY_BYTES
    private var lastFlushAt = 0L
    private var lastByteAt: Long? = null
    private val finished = AtomicBoolean(false)

    override fun contentType() = delegate.contentType()

    override fun contentLength() = delegate.contentLength()

    override fun source(): BufferedSource = source

    private val source: BufferedSource = object : ForwardingSource(delegate.source()) {
        // 中转缓冲：仅 captureBody=true 时使用；captureBody=false 直接透传到下游 sink，零额外拷贝。
        private val transit = Buffer()

        override fun read(sink: Buffer, byteCount: Long): Long {
            return try {
                if (!captureBody) {
                    val read = super.read(sink, byteCount)
                    if (read == -1L) {
                        finish(ResponseBodyStatus.EOF)
                        return -1L
                    }
                    if (read > 0) tapBytesOnly(read)
                    read
                } else {
                    val read = super.read(transit, byteCount)
                    if (read == -1L) {
                        finish(ResponseBodyStatus.EOF)
                        return -1L
                    }
                    if (read > 0) {
                        val chunk = transit.readByteArray()
                        sink.write(chunk)
                        tap(chunk)
                    }
                    read
                }
            } catch (t: Throwable) {
                val cancelled = isCallCanceled() || t is CancellationException
                val status = if (cancelled) ResponseBodyStatus.CANCELLED else ResponseBodyStatus.FAILED
                val source = when {
                    isCallCanceled() -> "okhttp-call-cancel"
                    t is CancellationException -> "coroutine-cancel"
                    else -> null
                }
                finish(status = status, error = formatThrowableChain(t), cancelSource = source)
                throw t
            }
        }

        override fun close() {
            if (!finished.get()) {
                val cancelled = isCallCanceled()
                finish(
                    status = if (cancelled) ResponseBodyStatus.CANCELLED else ResponseBodyStatus.CLOSED_EARLY,
                    cancelSource = if (cancelled) "okhttp-call-cancel" else null,
                )
            }
            super.close()
        }
    }.buffer()

    @Synchronized
    private fun tapBytesOnly(read: Long) {
        val now = System.currentTimeMillis()
        bytes += read
        lastByteAt = now
        if (now - lastFlushAt >= ResponseFlushIntervalMs) {
            lastFlushAt = now
            emit(done = false, status = ResponseBodyStatus.PENDING)
        }
    }

    @Synchronized
    private fun tap(chunk: ByteArray) {
        val now = System.currentTimeMillis()
        bytes += chunk.size
        lastByteAt = now
        appendText(chunk)
        // 已截断（文本封顶）时不再周期回写，定稿时统一 emit
        if (!truncated && now - lastFlushAt >= ResponseFlushIntervalMs) {
            lastFlushAt = now
            emit(done = false, status = ResponseBodyStatus.PENDING)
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
    private fun emit(
        done: Boolean,
        status: ResponseBodyStatus,
        error: String? = null,
        cancelSource: String? = null,
    ) {
        onProgress(
            ResponseBodyProgress(
                text = if (captureBody) text.toString() else null,
                bytes = bytes,
                truncated = truncated,
                done = done,
                status = status,
                error = error,
                lastByteAt = lastByteAt,
                cancelSource = cancelSource,
            ),
        )
    }

    // 收口（幂等）：首次终态锁定，后续 close() 不覆盖先前失败/取消。
    private fun finish(
        status: ResponseBodyStatus,
        error: String? = null,
        cancelSource: String? = null,
    ) {
        if (!finished.compareAndSet(false, true)) return
        emit(done = true, status = status, error = error, cancelSource = cancelSource)
    }

    private companion object {
        val EMPTY_BYTES = ByteArray(0)
    }
}