package com.mine.minechat.core.workenv.filecore

import com.mine.minechat.core.model.text.TextCodec
import com.mine.minechat.core.model.text.TextEncoding
import com.mine.minechat.core.model.text.WindowedTextSource
import java.io.File
import java.io.RandomAccessFile

// 窗口化文本源（M1.5 只读档）：对任意字节偏移按行随机读，整份绝不进内存。
//
// 两个核心机制：
//   ① **稀疏行索引**：每 SPARSE_EVERY 行记一次「该行起始的字节偏移」，索引只占
//      lineCount/SPARSE_EVERY 个 long。200MB / 1000 万行 ⇒ 40 万条 ⇒ 3.2MB，
//      而全量索引（每行一条）要 80MB，等于又把省下的内存吃回去。
//   ② **定锚重读**：要读第 N 行，取 N 之前最近的锚点，从该锚点字节位置顺读若干行，
//      跳到第 N 行。最多多读 SPARSE_EVERY 行，代价恒定。
//
// 行索引的建立必须流式扫一遍全文（字节级找 '\n'），不 decode：
// 200MB 扫一遍 ≈ 一秒级，只在打开时做一次；换来之后任意位置 O(锚距) 的读取。
internal class FileWindowedTextSource(
    private val file: File,
    override val encodingName: String,
) : WindowedTextSource {

    private val encoding: TextEncoding = TextEncoding.fromName(encodingName)
    override val totalBytes: Long = file.length()

    // 稀疏锚点：anchors[i] = 第 i*SPARSE_EVERY 行起始的字节偏移
    private var anchors: LongArray = LongArray(INIT_ANCHORS)
    private var anchorCount = 0

    override var lineCount: Int = 0
        private set

    // 文件是否以换行结尾（决定末行之后有没有那个"空行"，与 EditorDocument 口径对齐）
    private var endsWithNewline: Boolean = false

    init {
        buildIndex()
    }

    // 段 1：流式扫全文建稀疏索引（纯字节扫描，不 decode、不建 String）
    private fun buildIndex() {
        // UTF-16 的换行是 2 字节（0x0A 0x00 或 0x00 0x0A），不能按单字节 0x0A 找；
        // 且必须保持 2 字节对齐，否则跨块边界会把一个码元劈成两半。
        val wide = encoding == TextEncoding.Utf16Le || encoding == TextEncoding.Utf16Be ||
            encoding == TextEncoding.Utf16LeNoBom || encoding == TextEncoding.Utf16BeNoBom
        val le = encoding == TextEncoding.Utf16Le || encoding == TextEncoding.Utf16LeNoBom
        val step = if (wide) 2 else 1
        var line = 1
        var lineStart = encoding.bomSkip.toLong()
        pushAnchor(0, lineStart)
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(SCAN_CHUNK)
            var pos = encoding.bomSkip.toLong() // 已扫描到的绝对字节位置（恒 2 对齐于 UTF-16）
            raf.seek(pos)
            val n = raf.read(buf)
            // 用 carry 把上一块末尾落单的字节带到下一块开头，保证 wide 时恒对齐
            var carry = 0
            var read = n
            while (read > 0 || carry > 0) {
                // 拼出本轮可处理区间：[0, usable)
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
                // 未用的尾部字节（wide 落单）搬到 buf 开头，与下一块拼接
                carry = read - usable
                if (carry > 0) System.arraycopy(buf, usable, buf, 0, carry)
                raf.seek(pos)
                read = raf.read(buf, carry, buf.size - carry)
                if (read > 0) read += carry else if (carry > 0) {
                    // 末尾只剩半个码元（文件被截断），无处可判，收尾
                    read = 0
                    break
                }
            }
        }
        // 直接读末尾字节判断，不靠扫描过程推断
        endsWithNewline = detectTrailingNewline(wide, le)
        lineCount = line
    }

    // 文件是否以换行字节结尾（含 CRLF）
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
                // 末尾是 2 字节换行；CRLF 时还要看前两个字节
                fun isNl(a: Byte, b: Byte) = if (le) {
                    a == NL_BYTE && b == 0.toByte()
                } else {
                    a == 0.toByte() && b == NL_BYTE
                }
                if (len < 2) false
                else isNl(buf[len - 2], buf[len - 1]) ||
                    (len >= 4 && (isNl(buf[len - 4], buf[len - 3])))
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

    // 段 2：按行窗口读取（从最近锚点顺读，最多多读 SPARSE_EVERY 行）
    override fun readLines(fromLine: Int, toLine: Int): List<String> {
        if (toLine <= fromLine || fromLine >= lineCount) return emptyList()
        val start = fromLine.coerceAtLeast(0)
        val end = toLine.coerceAtMost(lineCount)
        // 空文件（或无内容文件）恒有一行空串：readFrom 读不出任何行，直接给
        if (totalBytes <= encoding.bomSkip) {
            return if (start == 0) listOf("") else emptyList()
        }
        val anchorIdx = start / SPARSE_EVERY
        val anchorLine = anchorIdx * SPARSE_EVERY
        val anchorOffset = if (anchorIdx < anchorCount) anchors[anchorIdx] else 0L
        val skip = start - anchorLine
        // 要的是 [start, end) 这么多行（不是 end-anchorLine，那是"从锚点起读多少"）
        val want = end - start
        val raw = readFrom(anchorOffset, skip, want)
        // 文件以换行结尾时，最后还有一个"空行"（编辑器口径：换行数+1 = 行数，
        // 与 EditorDocument.LineIndex 一致）。BufferedReader.readLine 不会返回它，补上。
        if (raw.size < want && end == lineCount && endsWithNewline) {
            return raw + ""
        }
        return raw
    }

    // 从 byteOffset 起顺读若干行，丢掉前 skipLines 行，返回接下来的 wantLines 行
    private fun readFrom(byteOffset: Long, skipLines: Int, wantLines: Int): List<String> {
        val out = ArrayList<String>(wantLines)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(byteOffset)
            // 必须经 BufferedInputStream：InputStreamReader 直接架在 RandomAccessFile 上
            // 会变成"一个字符一次 read()"，大窗口读取慢到不可用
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

    override fun close() {
        // 无常驻句柄：每次读取自开自关
    }

    // RandomAccessFile → InputStream 适配（只读，供 InputStreamReader 用）
    private class RafInputStream(private val raf: RandomAccessFile) : java.io.InputStream() {
        override fun read(): Int = raf.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = raf.read(b, off, len)
    }

    private companion object {
        // 每多少行记一个锚点：越小读得越快但索引越大。1024 行/锚：
        // 千万行 ⇒ 约 1 万锚（80KB）；单次最多多读 1024 行（约 20KB）
        const val SPARSE_EVERY = 1024
        const val INIT_ANCHORS = 1024
        const val SCAN_CHUNK = 64 * 1024
        const val IO_BUFFER = 32 * 1024
        val NL_BYTE: Byte = 0x0A.toByte()
    }
}
