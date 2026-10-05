package com.mine.minechat.feature.logcat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * [LogFileTrimmer] 对拍台：纯 JVM（只碰 java.io），覆盖裁剪语义与三条边界——
 * 行数记账（含末行无换行）、多字节字符边界、文件不足 [keepLines] 行时原样不动。
 */
class LogFileTrimmerTest {

    @TempDir
    lateinit var dir: File

    private fun writeLines(file: File, lines: List<String>, trailingNewline: Boolean = true) {
        file.writeText(
            buildString {
                lines.forEachIndexed { index, line ->
                    append(line)
                    if (index < lines.lastIndex || trailingNewline) append('\n')
                }
            }
        )
    }

    private fun expectText(lines: List<String>, trailingNewline: Boolean = true): String =
        buildString {
            lines.forEachIndexed { index, line ->
                append(line)
                if (index < lines.lastIndex || trailingNewline) append('\n')
            }
        }

    private fun numbered(count: Int, prefix: String = "line"): List<String> =
        (1..count).map { "$prefix-$it" }

    @Test
    fun `超出上限时只留末尾若干行`() {
        val file = File(dir, "a.log")
        val lines = numbered(10)
        writeLines(file, lines)

        assertEquals(3, LogFileTrimmer.trimTail(file, 3))
        assertEquals(expectText(lines.takeLast(3)), file.readText())
    }

    @Test
    fun `行数恰好等于上限时原样返回`() {
        val file = File(dir, "b.log")
        val lines = numbered(5)
        writeLines(file, lines)

        assertEquals(5, LogFileTrimmer.trimTail(file, 5))
        assertEquals(expectText(lines), file.readText())
    }

    @Test
    fun `不足上限时原样返回实际行数且不重写`() {
        val file = File(dir, "c.log")
        val lines = numbered(3)
        writeLines(file, lines)
        val before = file.lastModified()

        assertEquals(3, LogFileTrimmer.trimTail(file, 100))
        assertEquals(expectText(lines), file.readText())
        assertEquals(before, file.lastModified())
    }

    @Test
    fun `末行无换行符时也计为一行`() {
        val file = File(dir, "d.log")
        val lines = numbered(10)
        writeLines(file, lines, trailingNewline = false)

        assertEquals(3, LogFileTrimmer.trimTail(file, 3))
        assertEquals(expectText(lines.takeLast(3), trailingNewline = false), file.readText())
    }

    @Test
    fun `单行超长且无换行的文件裁到一行`() {
        val file = File(dir, "e.log")
        val lines = numbered(4) + "x".repeat(200_000)
        writeLines(file, lines, trailingNewline = false)

        assertEquals(1, LogFileTrimmer.trimTail(file, 1))
        assertEquals("x".repeat(200_000), file.readText())
    }

    @Test
    fun `跨多个扫描块的超长文件仍只留末尾若干行`() {
        val file = File(dir, "f.log")
        // 每行 ~300 字节 × 1000 行 ≈ 300KB，远超 64KB 的扫描块
        val lines = (1..1000).map { "log-$it-" + "y".repeat(280) }
        writeLines(file, lines)

        assertEquals(100, LogFileTrimmer.trimTail(file, 100))
        assertEquals(expectText(lines.takeLast(100)), file.readText())
    }

    @Test
    fun `切点落在多字节字符之间时不会劈开字符`() {
        val file = File(dir, "g.log")
        // 汉字在 UTF-8 里 3 字节；凑足跨块体量，让切点有极大概率落在某个汉字的字节序列内部
        val lines = (1..800).map { "第 $it 行：日志正文" + "汉".repeat(60) }
        writeLines(file, lines)

        val kept = LogFileTrimmer.trimTail(file, 50)
        assertEquals(50, kept)

        val text = file.readText()
        assertEquals(expectText(lines.takeLast(50)), text)
        // 劈开半个汉字会留下替换符
        assertTrue(!text.contains('�'), "裁剪后出现了无效字符，说明切点没落在字符边界上")
    }

    @Test
    fun `空文件返回零`() {
        val file = File(dir, "h.log")
        file.createNewFile()

        assertEquals(0, LogFileTrimmer.trimTail(file, 10))
        assertEquals("", file.readText())
    }

    @Test
    fun `文件不存在返回负一`() {
        assertEquals(-1, LogFileTrimmer.trimTail(File(dir, "missing.log"), 10))
    }

    @Test
    fun `上限非正数返回负一且不动文件`() {
        val file = File(dir, "i.log")
        val lines = numbered(10)
        writeLines(file, lines)

        assertEquals(-1, LogFileTrimmer.trimTail(file, 0))
        assertEquals(-1, LogFileTrimmer.trimTail(file, -5))
        assertEquals(expectText(lines), file.readText())
    }

    @Test
    fun `反复裁剪后内容始终等于末尾若干行`() {
        val file = File(dir, "j.log")
        val lines = (1..400).map { "round-$it-" + "z".repeat(160) }
        writeLines(file, lines)

        // 连裁三次：每次都从「当前内容」再取末尾，验证重写不会累积错位（临时文件残留 / 偏移算错）
        assertEquals(30, LogFileTrimmer.trimTail(file, 30))
        assertEquals(30, LogFileTrimmer.trimTail(file, 30))
        assertEquals(10, LogFileTrimmer.trimTail(file, 10))
        assertEquals(expectText(lines.takeLast(10)), file.readText())
        // 临时文件必须已被改名覆盖掉，不留残渣
        assertTrue(dir.listFiles()?.none { it.name.endsWith(".trim") } ?: true, "残留了 .trim 临时文件")
    }
}