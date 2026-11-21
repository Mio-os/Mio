package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.workenv.filecore.GrepHit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// GrepPages 纯函数单测：分页 / 三模式行构造 / 上下文行块 / 前缀回填。
class GrepPagesTest {

    @TempDir
    lateinit var root: File

    private fun hits(vararg pairs: Pair<String, Int>) =
        pairs.map { GrepHit(it.first, it.second, "hit") }

    @Test
    fun `分页跳过再截取`() {
        val items = (1..10).toList()
        assertEquals(listOf(1, 2, 3), GrepPages.page(items, 0, 3))
        assertEquals(listOf(4, 5, 6), GrepPages.page(items, 3, 3))
        assertEquals(emptyList<Int>(), GrepPages.page(items, 30, 3))
    }

    @Test
    fun `hasMore 两判据`() {
        assertFalse(GrepPages.hasMore(total = 10, offset = 0, returned = 10, engineTruncated = false))
        assertTrue(GrepPages.hasMore(total = 10, offset = 3, returned = 5, engineTruncated = false))
        assertTrue(GrepPages.hasMore(total = 5, offset = 0, returned = 5, engineTruncated = true))
    }

    @Test
    fun `content 行带行号与否`() {
        val lines = GrepPages.contentLines(hits("a.txt" to 3), showLineNumbers = true)
        assertEquals(listOf("a.txt:3: hit"), lines)
        assertEquals(listOf("a.txt: hit"), GrepPages.contentLines(hits("a.txt" to 3), showLineNumbers = false))
        assertEquals(listOf("ext/a.txt:3: hit"), GrepPages.contentLines(hits("a.txt" to 3), true, "ext/"))
    }

    @Test
    fun `files 去重保序、count 聚合计数`() {
        val h = hits("a.txt" to 1, "b.txt" to 2, "a.txt" to 9)
        assertEquals(listOf("a.txt", "b.txt"), GrepPages.fileLines(h))
        assertEquals(listOf("ext/a.txt", "ext/b.txt"), GrepPages.fileLines(h, "ext/"))
        assertEquals(listOf("a.txt: 2", "b.txt: 1"), GrepPages.countLines(h))
    }

    @Test
    fun `上下文行块现场读文件、块间分隔`() {
        File(root, "a.txt").writeText((1..10).joinToString("\n") { "L$it" })
        val h = listOf(GrepHit("a.txt", 4, "L4"))
        val lines = GrepPages.contextLines(h, root, before = 2, after = 1, showLineNumbers = true)
        assertEquals(listOf("a.txt:2: L2", "a.txt:3: L3", "a.txt:4: L4", "a.txt:5: L5"), lines)
        // 双块之间 -- 分隔；越界行（文件头之前）自然缺失
        val two = GrepPages.contextLines(
            listOf(GrepHit("a.txt", 1, "L1"), GrepHit("a.txt", 8, "L8")),
            root, 2, 1, true,
        )
        assertEquals(
            listOf("a.txt:1: L1", "a.txt:2: L2", "--", "a.txt:6: L6", "a.txt:7: L7", "a.txt:8: L8", "a.txt:9: L9"),
            two,
        )
    }

    @Test
    fun `上下文文件缺失只剩命中行`() {
        val h = listOf(GrepHit("ghost.txt", 4, "hit"))
        assertEquals(listOf("ghost.txt:4: hit"), GrepPages.contextLines(h, root, 2, 2, true))
        assertEquals(listOf("ghost.txt:4: hit"), GrepPages.contextLines(h, null, 2, 2, true))
    }
}
