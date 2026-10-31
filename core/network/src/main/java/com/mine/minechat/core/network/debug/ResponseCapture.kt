package com.mine.minechat.core.network.debug

import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.util.concurrent.atomic.AtomicBoolean

/** 流式回写间隔：SSE 每秒几十个 chunk，每个都回写 = 整表重建 + 重组风暴，250ms 合并一次。 */
internal const val ResponseFlushIntervalMs = 250L

/**
 * 响应体是否为可读文本（决定是否采集正文）：
 *  - `text/` 开头的 MIME（含 `text/event-stream`）、JSON 家族、ndjson / jsonl、form、XML 家族。
 *
 * 二进制（图片 / 音频 / 视频）不采集正文——共享 client 上还跑着 Coil 图片、生图下载、TTS 音频，
 * 抄进内存环形缓冲就是几十 MB 的白账；这类响应连 tee 都不包（零拷贝）。
 * 缺 Content-Type 时**按文本采**：头缺失本身就是要排查的现场，且采集有字符上限兜底。
 */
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

/**
 * UTF-8 安全前缀长度：返回 `bytes[0, size)` 里**完整**字符序列的末尾位置。
 * 只在末尾被读边界切断时回退（最多回看 3 字节）——不回退就会把多字节字符劈成两半，
 * 中文/emoji 流式响应必然踩到（一次 `read` 的边界与字符边界无关）。
 */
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

/**
 * 响应体三通管：把下游读到的字节顺手抄进缓冲（**不额外读**、不阻塞、不改时序），
 * 边收边按 [ResponseFlushIntervalMs] 回写，EOF / close / 异常断开时定稿。
 *
 * 只覆盖文本响应（见 [isTextualContentType]，由拦截器判）；`contentType` / `contentLength`
 * 原样透传（SSE 的 length 为 -1）。
 *
 * 口径说明：抄的是**已从 socket 读到的字节**，而 Okio 会预读（一次 `read` 8KB 级），所以取消时
 * 采集内容可能比「界面上已渲染的字」略多——那是真实到达的字节，调试时以它为准。
 */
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
        // 中转缓冲：上游读到的字节先落这里，再原样转给下游（不改字节、不改顺序、不改长度）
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
        // 已截断（= 文本已封顶，不再增长）时不再周期回写：长挂连接（MCP GET）会一直有字节进来，
        // 没必要每 500ms 复制一份定长正文；定稿时统一 emit。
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

    /** 收口（幂等）：EOF / 正常 close / 取消 / 异常都会走到这里，半截响应同样落盘。 */
    private fun finish() {
        if (!finished.compareAndSet(false, true)) return
        emit(done = true)
    }

    private companion object {
        val EMPTY_BYTES = ByteArray(0)
    }
}