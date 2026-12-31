package com.mine.mio.core.model.text

import java.io.File
import java.io.RandomAccessFile

// 窗口化文本源（本机工作区与远端缓存共用单一实现）：对任意字节偏移按行随机读，整份绝不进内存。
// 稀疏行索引（每 1024 行一锚）+ 定锚顺读，支持 200MB 大文件低内存只读浏览。
class FileWindowedTextSource(
    private val file: File,
    override val encodingName: String,
) : WindowedTextSource {

    private val encoding: TextEncoding = TextEncoding.fromName(encodingName)
    override val totalBytes: Long = file.length()

    private var anchors: LongArray = LongArray(INIT_ANCHORS)
    private var anchorCount = 0

    override var lineCount: Int = 0
        private set

    private var endsWithNewline: Boolean = false

    init {
        buildIndex()
    }

    private fun buildIndex() {
        val wide = encoding == TextEncoding.Utf16Le || encoding == TextEncoding.Utf16Be ||
            encoding == TextEncoding.Utf16LeNoBom || encoding == TextEncoding.Utf16BeNoBom
        val le = encoding == TextEncoding.Utf16Le || encoding == TextEncoding.Utf16LeNoBom
        val step = if (wide) 2 else 1
        var line = 1
        var lineStart = encoding.bomSkip.toLong()
        pushAnchor(0, lineStart)
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(SCAN_CHUNK)
            var pos = encoding.bomSkip.toLong()
            raf.seek(pos)
            val n = raf.read(buf)
            var carry = 0
            var read = n
            while (read > 0 || carry > 0) {
                var usable = read
                if (wide) usable = (usable - (usable % 2))
                var i = 0
                while (i < usable) {
                    val isNl = if (wide) {
                        if (le) {
                            buf[i] == NL_BYTE && buf[i + 1] == 0.toByte()
                        } else {
                            buf[i] == 0.toByte() && buf[i + 1] == NL_BYTE
                        }
                    } else {
                        buf[i] == NL_BYTE
                    }
                    if (isNl) {
                        lineStart = pos + i + step
                        pushAnchor(line, lineStart)
                        line++
                    }
                    i += step
                }
                pos += usable
                carry = read - usable
                if (carry > 0) System.arraycopy(buf, usable, buf, 0, carry)
                raf.seek(pos)
                read = raf.read(buf, carry, buf.size - carry)
                if (read > 0) read += carry else if (carry > 0) {
                    read = 0
                    break
                }
            }
        }
        endsWithNewline = detectTrailingNewline(wide, le)
        lineCount = line
    }

    private fun detectTrailingNewline(wide: Boolean, le: Boolean): Boolean {
        if (totalBytes <= encoding.bomSkip) return false
        RandomAccessFile(file, "r").use { raf ->
            val tail = if (wide) 4 else 2
            val start = (totalBytes - tail).coerceAtLeast(encoding.bomSkip.toLong())
            val len = (totalBytes - start).toInt()
            if (len <= 0) return false
            raf.seek(start)
            val buf = ByteArray(len)
            if (raf.read(buf) != len) return false
            return if (wide) {
                fun isNl(a: Byte, b: Byte) = if (le) {
                    a == NL_BYTE && b == 0.toByte()
                } else {
                    a == 0.toByte() && b == NL_BYTE
                }
                if (len < 2) false
                else isNl(buf[len - 2], buf[len - 1]) ||
                    (len >= 4 && isNl(buf[len - 4], buf[len - 3]))
            } else {
                buf[len - 1] == NL_BYTE
            }
        }
    }

    private fun pushAnchor(line: Int, offset: Long) {
        if (line % SPARSE_EVERY != 0) return
        val idx = line / SPARSE_EVERY
        if (idx >= anchors.size) {
            var cap = anchors.size
            while (cap <= idx) cap = cap shl 1
            anchors = anchors.copyOf(cap)
        }
        anchors[idx] = offset
        if (idx + 1 > anchorCount) anchorCount = idx + 1
    }

    override fun readLines(fromLine: Int, toLine: Int): List<String> {
        if (toLine <= fromLine || fromLine >= lineCount) return emptyList()
        val start = fromLine.coerceAtLeast(0)
        val end = toLine.coerceAtMost(lineCount)
        if (totalBytes <= encoding.bomSkip) {
            return if (start == 0) listOf("") else emptyList()
        }
        val anchorIdx = start / SPARSE_EVERY
        val anchorLine = anchorIdx * SPARSE_EVERY
        val anchorOffset = if (anchorIdx < anchorCount) anchors[anchorIdx] else 0L
        val skip = start - anchorLine
        val want = end - start
        val raw = readFrom(anchorOffset, skip, want)
        if (raw.size < want && end == lineCount && endsWithNewline) {
            return raw + ""
        }
        return raw
    }

    private fun readFrom(byteOffset: Long, skipLines: Int, wantLines: Int): List<String> {
        val out = ArrayList<String>(wantLines)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(byteOffset)
            val reader = java.io.BufferedReader(
                java.io.InputStreamReader(
                    java.io.BufferedInputStream(RafInputStream(raf), IO_BUFFER),
                    TextCodec.charsetFor(encoding),
                ),
                IO_BUFFER,
            )
            var line = 0
            while (line < skipLines + wantLines) {
                val text = reader.readLine() ?: break
                if (line >= skipLines) out.add(text)
                line++
            }
        }
        return out
    }

    override fun close() = Unit

    private class RafInputStream(private val raf: RandomAccessFile) : java.io.InputStream() {
        override fun read(): Int = raf.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = raf.read(b, off, len)
    }

    companion object {
        private const val SPARSE_EVERY = 1024
        private const val INIT_ANCHORS = 1024
        private const val SCAN_CHUNK = 64 * 1024
        private const val IO_BUFFER = 32 * 1024
        private val NL_BYTE: Byte = 0x0A.toByte()

        fun open(file: File): FileWindowedTextSource {
            val sample = ByteArray(minOf(file.length(), TextCodec.SNIFF_BYTES.toLong()).toInt().coerceAtLeast(0))
            if (sample.isNotEmpty()) {
                file.inputStream().use { input ->
                    var off = 0
                    while (off < sample.size) {
                        val r = input.read(sample, off, sample.size - off)
                        if (r <= 0) break
                        off += r
                    }
                }
            }
            val detected = TextCodec.detect(sample)
            return FileWindowedTextSource(file, detected.displayName)
        }
    }
}
