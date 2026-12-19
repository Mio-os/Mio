package com.mine.mio.core.network.http

import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSink
import okio.Sink
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

// 单行 SSE / 有界响应读取上限：防止恶意或异常上游无换行/超大响应导致 OOM。
internal const val MAX_SSE_LINE_BYTES = 4L * 1024 * 1024

internal class ResponseSizeLimitException(message: String) : IOException(message)

// 按上限流式读取二进制响应体，拒绝超限 Content-Length 及未知长度 chunked 超量流。
internal fun ResponseBody.readBytesBounded(maxBytes: Long, label: String): ByteArray {
    val declared = contentLength()
    if (declared > maxBytes) {
        throw ResponseSizeLimitException("$label 响应体积超过上限（最大 $maxBytes 字节）")
    }
    val initialCap = if (declared in 1L..1_048_576L) declared.toInt() else 8 * 1024
    val out = ByteArrayOutputStream(initialCap)
    val source = source()
    val buf = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
        val read = source.read(buf)
        if (read < 0) break
        total += read
        if (total > maxBytes) {
            throw ResponseSizeLimitException("$label 响应体积超过上限（最大 $maxBytes 字节）")
        }
        out.write(buf, 0, read)
    }
    return out.toByteArray()
}

// 按上限流式读取文本响应体。
internal fun ResponseBody.readUtf8Bounded(maxBytes: Long, label: String): String {
    val charset = contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
    return String(readBytesBounded(maxBytes, label), charset)
}

// 有界流式复制（用于大媒体/视频落盘下载），边拷边检查总字节上限。
internal fun InputStream.copyToBounded(output: OutputStream, maxBytes: Long, label: String): Long {
    val buf = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val read = read(buf)
        if (read < 0) break
        total += read
        if (total > maxBytes) {
            throw ResponseSizeLimitException("$label 下载体积超过上限（最大 $maxBytes 字节）")
        }
        output.write(buf, 0, read)
    }
    return total
}

// 有界 InputStream 包装（用于 Jackson 流式 JSON 读取等直接消费 InputStream 的场景）。
internal fun InputStream.bounded(maxBytes: Long, label: String): InputStream = object : InputStream() {
    private var total = 0L

    override fun read(): Int {
        val b = this@bounded.read()
        if (b >= 0) {
            total++
            if (total > maxBytes) {
                throw ResponseSizeLimitException("$label 响应体积超过上限（最大 $maxBytes 字节）")
            }
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = this@bounded.read(b, off, len)
        if (n > 0) {
            total += n
            if (total > maxBytes) {
                throw ResponseSizeLimitException("$label 响应体积超过上限（最大 $maxBytes 字节）")
            }
        }
        return n
    }

    override fun close() = this@bounded.close()
}

// 有界按行读取（基于 Okio readUtf8LineStrict）：正常 EOF 返回 null，无尾换行末行安全返回，超限单行立即抛出 ResponseSizeLimitException。
internal fun BufferedSource.readUtf8LineOrNullBounded(maxBytes: Long = MAX_SSE_LINE_BYTES): String? {
    if (exhausted()) return null
    val nl = indexOf('\n'.code.toByte(), 0L, maxBytes + 1)
    if (nl != -1L) {
        return readUtf8LineStrict(maxBytes)
    }
    if (request(maxBytes + 1)) {
        throw ResponseSizeLimitException("SSE 单行响应超过长度上限（最大 $maxBytes 字节）")
    }
    val remaining = buffer.size
    if (remaining == 0L) return null
    val tail = readUtf8(remaining)
    return if (tail.endsWith('\r')) tail.dropLast(1) else tail
}

internal fun BufferedSource.boundedLines(maxLineBytes: Long = MAX_SSE_LINE_BYTES): Sequence<String> = sequence {
    while (true) {
        val line = readUtf8LineOrNullBounded(maxLineBytes) ?: break
        yield(line)
    }
}

// 有界 Sink 包装（用于 NetworkDebugInterceptor 限制单条请求体抓包落盘体积）。
internal class BoundedSink(
    delegate: Sink,
    private val maxBytes: Long,
    private val label: String = "请求体抓包",
) : ForwardingSink(delegate) {
    var writtenBytes: Long = 0L
        private set

    override fun write(source: Buffer, byteCount: Long) {
        if (writtenBytes + byteCount > maxBytes) {
            throw ResponseSizeLimitException("$label 超过单条大小上限（最大 $maxBytes 字节）")
        }
        super.write(source, byteCount)
        writtenBytes += byteCount
    }
}
