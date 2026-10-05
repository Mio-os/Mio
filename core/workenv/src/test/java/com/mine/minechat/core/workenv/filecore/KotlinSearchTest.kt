package com.mine.minechat.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** [KotlinSearch] 6 例：命中行号 / 上限截断 / 二进制与大文件跳过 / 行截断 / glob 走树。 */
class KotlinSearchTest {

    @TempDir
    lateinit var root: File

    private fun grep(pattern: String, maxResults: Int = 100, glob: String? = null) =
        KotlinSearch.grep(
            root = root,
            start = root,
            regex = Regex(pattern),
            globRegex = glob?.let { GlobMatcher.toRegex(it) },
            globPattern = glob,
            maxResults = maxResults,
        )

    @Test
    fun `命中带相对路径与一行起行号`() {
        File(root, "sub").mkdirs()
        File(root, "sub/a.txt").writeText("line1\nfind me\nline3")
        val (hits, truncated) = grep("find")
        assertFalse(truncated)
        assertEquals(1, hits.size)
        assertEquals("sub/a.txt", hits[0].relPath)
        assertEquals(2, hits[0].lineNumber)
        assertEquals("find me", hits[0].text)
    }

    @Test
    fun `达上限即截断（truncated=true 且条数恰满）`() {
        File(root, "many.txt").writeText((1..50).joinToString("\n") { "hit $it" })
        val (hits, truncated) = grep("hit", maxResults = 10)
        assertTrue(truncated)
        assertEquals(10, hits.size)
        assertEquals(1, hits[0].lineNumber)
    }

    @Test
    fun `二进制文件跳过（NUL 嗅探）`() {
        File(root, "bin.dat").writeBytes(byteArrayOf(0x68, 0x00, 0x69))
        File(root, "txt.txt").writeText("hit")
        val (hits, _) = grep("h.t")
        assertEquals(listOf("txt.txt"), hits.map { it.relPath })
        assertTrue(KotlinSearch.isProbablyBinary(File(root, "bin.dat")))
        assertFalse(KotlinSearch.isProbablyBinary(File(root, "txt.txt")))
    }

    @Test
    fun `超过单文件上限的大文件跳过`() {
        File(root, "big.txt").writeText("hit\n".repeat((WorkEnvLimits.GREP_MAX_FILE_BYTES / 2).toInt())) // 远超 512K
        File(root, "small.txt").writeText("hit")
        val (hits, _) = grep("hit")
        assertEquals(listOf("small.txt"), hits.map { it.relPath })
    }

    @Test
    fun `超长行截断带省略号`() {
        val long = "x".repeat(WorkEnvLimits.MAX_LINE_CHARS + 50) + " hit"
        File(root, "long.txt").writeText(long)
        val (hits, _) = grep("hit")
        assertEquals(WorkEnvLimits.MAX_LINE_CHARS + 1, hits[0].text.length) // 200 字 + "…"
        assertTrue(hits[0].text.endsWith("…"))
    }

    @Test
    fun `glob 走树命中文件与目录、起点自身不进结果`() {
        File(root, "src").mkdirs()
        File(root, "src/Main.kt").writeText("a")
        File(root, "src/note.md").writeText("b")
        File(root, "lib.kt").writeText("c")
        val entries = KotlinSearch.globWalk(root, root, GlobMatcher.toRegex("*.kt"), "*.kt")
        assertEquals(setOf("lib.kt", "src/Main.kt"), entries.map { it.relPath }.toSet())
        // 目录也参与匹配：模式 "src*" 命中目录 src
        val dirHits = KotlinSearch.globWalk(root, root, GlobMatcher.toRegex("src*"), "src*")
        assertTrue(dirHits.any { it.relPath == "src" && it.isDirectory })
    }
}
