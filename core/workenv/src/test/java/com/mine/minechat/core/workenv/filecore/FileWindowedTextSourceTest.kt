package com.mine.minechat.core.workenv.filecore

import com.mine.minechat.core.model.text.TextCodec
import com.mine.minechat.core.model.text.TextEncoding
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// 窗口化文本源（M1.5 只读档）回归：核心是**任意行窗口读出来的内容必须与朴素全文切分一致**。
// 这套东西一旦错位（锚点偏了/UTF-16 劈半个码元），用户看到的是错行错内容，
// 而且大文件下极难肉眼发现——必须靠对拍钉死。
class FileWindowedTextSourceTest {

    @TempDir
    lateinit var dir: File

    private fun write(name: String, text: String, enc: TextEncoding = TextEncoding.Utf8): File {
        val f = File(dir, name)
        f.writeBytes(TextCodec.encode(text, enc))
        return f
    }

    // 朴素对照：全文按行切分。
    // 口径必须与 EditorDocument.LineIndex 一致：行数 = 换行数 + 1，
    // 所以以换行结尾的文本末尾还有一个空行（"a\n" = 两行：a 和 空串）。
    private fun naiveLines(text: String): List<String> =
        if (text.isEmpty()) listOf("") else text.split("\n")

    // ── 基本正确性：任意窗口读出的行 = 全文中对应的行 ──

    private fun assertWindowsMatch(fullText: String, file: File, encName: String) {
        val src = FileWindowedTextSource(file, encName)
        val expect = naiveLines(fullText)
        assertEquals(expect.size, src.lineCount, "总行数不符")
        // 逐个窗口抽查（含边界、空窗口、越界）
        val probes = listOf(
            0 to 1, 0 to 5, 0 to expect.size,
            1 to 2, 2 to 9, 5 to 100,
            (expect.size - 2).coerceAtLeast(0) to expect.size,
            expect.size to expect.size + 10,
            -5 to 3,
        )
        for ((from, to) in probes) {
            val got = src.readLines(from, to)
            val safeFrom = from.coerceIn(0, expect.size)
            val safeTo = to.coerceIn(safeFrom, expect.size)
            val want = expect.subList(safeFrom, safeTo)
            assertEquals(want, got, "窗口 [$from,$to) 内容不符")
        }
        src.close()
    }

    @Test
    fun `UTF-8 小文件任意窗口对拍`() {
        val text = (0 until 50).joinToString("\n") { "第 $it 行内容" }
        val f = write("a.txt", text)
        assertWindowsMatch(text, f, "UTF-8")
    }

    // 跨稀疏锚点（SPARSE_EVERY = 1024）：必须真读够行数才能验证锚点平移没错
    @Test
    fun `跨稀疏锚点的大文件窗口对拍`() {
        val text = (0 until 3000).joinToString("\n") { "line-$it" }
        val f = write("big.log", text)
        assertWindowsMatch(text, f, "UTF-8")
    }

    @Test
    fun `从锚点中间的窗口也正确`() {
        val text = (0 until 3000).joinToString("\n") { "L$it" }
        val f = write("mid.log", text)
        val src = FileWindowedTextSource(f, "UTF-8")
        val expect = naiveLines(text)
        // 1024 是锚点行；取它前后各一段，跨锚点边界读
        for (from in listOf(1000, 1023, 1024, 1025, 2047, 2048, 2049)) {
            val to = (from + 40).coerceAtMost(expect.size)
            if (from >= expect.size) continue
            assertEquals(expect.subList(from, to), src.readLines(from, to), "起点 $from 不符")
        }
        src.close()
    }

    // ── UTF-16：跨 64KB 块边界不得劈开一个码元 ──

    @Test
    fun `UTF-16LE 大文件窗口读正确`() {
        // 让内容超过一个 SCAN_CHUNK(64KB)，逼出跨块奇偶对齐问题
        val text = (0 until 5000).joinToString("\n") { "中文内容测试第 ${it} 行，含多字节字符" }
        val f = write("w16le.txt", text, TextEncoding.Utf16Le)
        assertWindowsMatch(text, f, "UTF-16 LE")
    }

    @Test
    fun `UTF-16BE 大文件窗口读正确`() {
        val text = (0 until 5000).joinToString("\n") { "BE 内容 ${it}" }
        val f = write("w16be.txt", text, TextEncoding.Utf16Be)
        assertWindowsMatch(text, f, "UTF-16 BE")
    }

    @Test
    fun `GB18030 大文件窗口读正确`() {
        val text = (0 until 4000).joinToString("\n") { "GBK 中文第 ${it} 行" }
        val f = write("gbk.txt", text, TextEncoding.Gb18030)
        assertWindowsMatch(text, f, "GB18030")
    }

    // ── 边界：空文件 / 无换行 / 尾部换行 / CRLF ──

    @Test
    fun `空文件行数为一行且窗口为空串`() {
        val f = write("empty.txt", "")
        val src = FileWindowedTextSource(f, "UTF-8")
        assertEquals(1, src.lineCount, "空文件也有一行（第 0 行是空串）")
        assertEquals(listOf(""), src.readLines(0, 1))
        src.close()
    }

    @Test
    fun `无换行单行文件`() {
        val text = "只有一行没有任何换行"
        val f = write("one.txt", text)
        assertWindowsMatch(text, f, "UTF-8")
    }

    @Test
    fun `尾部换行不产生额外空行的错觉`() {
        val text = "a\nb\nc\n"
        val f = write("tail.txt", text)
        val src = FileWindowedTextSource(f, "UTF-8")
        val naive = naiveLines(text)
        assertEquals(naive.size, src.lineCount)
        assertEquals(naive, src.readLines(0, naive.size))
        src.close()
    }

    @Test
    fun `CRLF 不残留回车符`() {
        val text = "a\r\nb\r\nc"
        val f = File(dir, "crlf.txt").apply { writeBytes(text.toByteArray(Charsets.UTF_8)) }
        val src = FileWindowedTextSource(f, "UTF-8")
        val got = src.readLines(0, 3)
        assertEquals(listOf("a", "b", "c"), got, "行内容不得带 \\r")
        src.close()
    }

    @Test
    fun `越界窗口自动收窄不抛`() {
        val f = write("s.txt", "x\ny")
        val src = FileWindowedTextSource(f, "UTF-8")
        assertEquals(emptyList<String>(), src.readLines(5, 10))
        assertEquals(emptyList<String>(), src.readLines(2, 2))
        assertTrue(src.readLines(0, 100).isNotEmpty())
        src.close()
    }
}
