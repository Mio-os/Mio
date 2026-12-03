package com.mine.mio.core.workenv.process

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

// 进程日志文件并发安全读取器：支持在进程运行中实时按字节偏移增量读或尾读，
// 自动对齐 UTF-8 多字节字符边界，不把完整大日志一次性读入内存。
object ProcessLogReader {

    const val DEFAULT_LIMIT_CHARS = 8_000
    const val MAX_LIMIT_CHARS = 20_000
    const val DEFAULT_INLINE_MAX_CHARS = 24_000
    const val DEFAULT_TAIL_PREVIEW_CHARS = 2_000

    data class LogSlice(
        val text: String,
        val startOffset: Long,
        val nextOffset: Long,
        val totalBytes: Long,
        val hasMore: Boolean,
    )

    data class InlineSummary(
        val text: String,
        val totalBytes: Long,
        val truncated: Boolean,
    )

    // 按字节偏移读取最多 maxChars 个字符；nextOffset 严格落在已解码字节边界，可供下次精确续读。
    fun readSlice(
        file: File,
        offsetBytes: Long = 0L,
        maxChars: Int = DEFAULT_LIMIT_CHARS,
    ): LogSlice {
        if (!file.isFile) return LogSlice("", 0L, 0L, 0L, hasMore = false)
        val limit = maxChars.coerceIn(1, MAX_LIMIT_CHARS)
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val total = raf.length()
                val start = offsetBytes.coerceIn(0L, total)
                if (start >= total) {
                    return@use LogSlice("", start, total, total, hasMore = false)
                }
                val toRead = minOf((total - start), limit.toLong() * 4L + 16L).toInt()
                val raw = ByteArray(toRead)
                raf.seek(start)
                val actual = readFullyUpTo(raf, raw)
                if (actual <= 0) {
                    return@use LogSlice("", start, start, total, hasMore = false)
                }
                val decoded = decodeBounded(raw, actual, limit, atEof = start + actual >= total)
                val next = start + decoded.bytesConsumed
                LogSlice(
                    text = decoded.text,
                    startOffset = start,
                    nextOffset = next,
                    totalBytes = total,
                    hasMore = next < total,
                )
            }
        }.getOrElse { LogSlice("", 0L, 0L, 0L, hasMore = false) }
    }

    // 读取文件尾部最多 maxChars 个字符，用于运行中查看实时进度或超时转后台时的即时预览。
    fun readTail(
        file: File,
        maxChars: Int = DEFAULT_TAIL_PREVIEW_CHARS,
    ): LogSlice {
        if (!file.isFile) return LogSlice("", 0L, 0L, 0L, hasMore = false)
        val limit = maxChars.coerceIn(1, MAX_LIMIT_CHARS)
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val total = raf.length()
                if (total == 0L) return@use LogSlice("", 0L, 0L, 0L, hasMore = false)
                val windowBytes = minOf(total, limit.toLong() * 4L + 32L).toInt()
                val rawStart = total - windowBytes
                val raw = ByteArray(windowBytes)
                raf.seek(rawStart)
                val actual = readFullyUpTo(raf, raw)
                if (actual <= 0) return@use LogSlice("", total, total, total, hasMore = false)
                // 若从文件中段切入，跳过开头的 UTF-8 续字节（10xxxxxx），避免首字乱码
                var skip = 0
                if (rawStart > 0L) {
                    while (skip < actual && skip < 4 && (raw[skip].toInt() and 0xC0) == 0x80) {
                        skip++
                    }
                }
                val text = String(raw, skip, actual - skip, Charsets.UTF_8)
                val trimmed = if (text.length > limit) text.takeLast(limit) else text
                val droppedBytes = if (text.length > limit) {
                    text.substring(0, text.length - limit).toByteArray(Charsets.UTF_8).size.toLong()
                } else {
                    0L
                }
                val startOffset = (rawStart + skip + droppedBytes).coerceIn(0L, total)
                LogSlice(
                    text = trimmed,
                    startOffset = startOffset,
                    nextOffset = total,
                    totalBytes = total,
                    hasMore = false,
                )
            }
        }.getOrElse { LogSlice("", 0L, 0L, 0L, hasMore = false) }
    }

    // 前台快速完成摘要：未超预算返回全文；超预算保留头尾并标明完整日志已保留在文件。
    fun readHeadAndTail(
        file: File,
        maxInlineChars: Int = DEFAULT_INLINE_MAX_CHARS,
    ): InlineSummary {
        if (!file.isFile) return InlineSummary("", 0L, truncated = false)
        val total = file.length()
        if (total == 0L) return InlineSummary("", 0L, truncated = false)
        val headLimit = maxInlineChars.coerceAtLeast(512)
        val full = readSlice(file, offsetBytes = 0L, maxChars = headLimit)
        if (!full.hasMore) {
            return InlineSummary(full.text, total, truncated = false)
        }
        val half = headLimit / 2
        val head = readSlice(file, offsetBytes = 0L, maxChars = half)
        val tail = readTail(file, maxChars = half)
        val omittedBytes = (total - head.nextOffset - (total - tail.startOffset)).coerceAtLeast(0L)
        val combined = buildString {
            append(head.text.trimEnd())
            append("\n\n... [已省略约 ")
            append(formatBytes(omittedBytes))
            append("，完整输出共 ")
            append(formatBytes(total))
            append(" 保存在日志文件] ...\n\n")
            append(tail.text.trimStart())
        }
        return InlineSummary(combined, total, truncated = true)
    }

    private data class Decoded(val text: String, val bytesConsumed: Int)

    private fun decodeBounded(raw: ByteArray, length: Int, maxChars: Int, atEof: Boolean): Decoded {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val inBuf = ByteBuffer.wrap(raw, 0, length)
        val outBuf = CharBuffer.allocate(maxChars)
        decoder.decode(inBuf, outBuf, atEof)
        if (atEof) decoder.flush(outBuf)
        outBuf.flip()
        return Decoded(outBuf.toString(), inBuf.position())
    }

    private fun readFullyUpTo(raf: RandomAccessFile, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = raf.read(buf, total, buf.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    internal fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
