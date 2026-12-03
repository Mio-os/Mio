package com.mine.mio.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// KotlinSearch 测试：命中行号、上限截断、二进制与大文件跳过、行截断、glob 走树。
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
    fun `超过单文件上限的大文件记录到 skippedLargeFiles 不静默丢失`() {
        File(root, "big.txt").writeText("hit\n".repeat(100))
        File(root, "small.txt").writeText("hit")
        val res = KotlinSearch.grepContent(
            root = root,
            start = root,
            regex = Regex("hit"),
            globRegex = null,
            globPattern = null,
            maxFileBytes = 100L,
        )
        assertEquals(listOf("small.txt"), res.hits.map { it.relPath })
        assertEquals(listOf("big.txt"), res.skippedLargeFiles.map { it.relPath })
    }

    @Test
    fun `count 与 files_with_matches 不受 250 行窗口截断且支持单文件与跳过 git`() {
        File(root, ".git").mkdirs()
        File(root, ".git/config").writeText("hit inside git\n")
        File(root, "a_many.txt").writeText((1..400).joinToString("\n") { "hit $it" })
        File(root, "b_other.txt").writeText("hit once\n")

        val counts = KotlinSearch.grepCounts(root, root, Regex("hit"), null, null, maxFiles = 10)
        assertEquals(listOf(GrepFileCount("a_many.txt", 400), GrepFileCount("b_other.txt", 1)), counts.counts)

        val files = KotlinSearch.grepFilesWithMatches(root, root, Regex("hit"), null, null, maxFiles = 10)
        assertEquals(listOf("a_many.txt", "b_other.txt"), files.files)

        // 单文件目标直接搜索
        val single = KotlinSearch.grepCounts(root, File(root, "a_many.txt"), Regex("hit"), null, null)
        assertEquals(listOf(GrepFileCount("a_many.txt", 400)), single.counts)
    }

    @Test
    fun `multiline 跨行匹配与 glob 按修改时间倒序排列`() {
        val older = File(root, "old.kt").apply {
            writeText("fun alpha(\n    x: Int\n)")
            setLastModified(1_700_000_000_000L)
        }
        val newer = File(root, "new.kt").apply {
            writeText("val ok = 1")
            setLastModified(1_800_000_000_000L)
        }
        val ml = KotlinSearch.grepContent(
            root = root,
            start = root,
            regex = Regex("fun alpha\\(.*?x: Int", setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL)),
            globRegex = null,
            globPattern = null,
            multiline = true,
        )
        assertEquals(1, ml.hits.size)
        assertEquals(older.name, ml.hits[0].relPath)
        assertEquals(1, ml.hits[0].lineNumber)

        val globbed = KotlinSearch.globWalk(root, root, GlobMatcher.toRegex("*.kt"), "*.kt")
        assertEquals(listOf(newer.name, older.name), globbed.map { it.relPath })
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
