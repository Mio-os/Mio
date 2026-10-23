package com.mine.minechat.feature.chat.message.parts

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [toolLineOffsets] / [toolPageEnd] / [toolVisibleEnd] 6 例（工具结果分行分段）：
 * 偏移表含末位 / 300 行先到 / 2 万字符先到 / 超长单行不拆 / 多页无重叠覆盖全部 / 页数超总量夹边界。
 */
class ToolResultPagingTest {

    private fun text(lines: Int, charsPerLine: Int = 10): String =
        (0 until lines).joinToString("\n") { "字".repeat(charsPerLine) }

    @Test
    fun `偏移表_含末位且能切出每行`() {
        val t = "a\nbb\nccc"
        val offsets = toolLineOffsets(t)
        assertEquals(listOf(0, 2, 5, 8), offsets.toList())
        // 切片含行尾换行（保证逐行渲染时换行不丢）
        assertEquals("bb\n", t.substring(offsets[1], offsets[2]))
    }

    @Test
    fun `行数先到_一页正好 300 行`() {
        val t = text(1_000)
        val offsets = toolLineOffsets(t)
        assertEquals(ToolPageMaxLines, toolPageEnd(offsets, 0))
        assertEquals(ToolPageMaxLines, toolVisibleEnd(offsets, 1))
    }

    @Test
    fun `字符预算先到_一页装不满 300 行`() {
        val t = text(500, charsPerLine = 1_900) // 每行 1901 字符（含换行）⇒ 2 万预算只装 10 行
        val offsets = toolLineOffsets(t)
        val end = toolPageEnd(offsets, 0)
        assertTrue(end < ToolPageMaxLines, "预算应先到: $end")
        assertEquals(10, end)
        assertTrue(offsets[end] - offsets[0] <= ToolPageCharBudget)
    }

    @Test
    fun `超长单行_自成一批不拆`() {
        val t = "x".repeat(ToolPageCharBudget + 1) + "\n短行"
        val offsets = toolLineOffsets(t)
        assertEquals(1, toolPageEnd(offsets, 0), "超预算行单独成页，绝不与后继合并")
        assertEquals(1, toolVisibleEnd(offsets, 1))
        assertEquals(2, toolVisibleEnd(offsets, 2))
    }

    @Test
    fun `多页累加_无重叠且覆盖全部`() {
        val t = text(700)
        val offsets = toolLineOffsets(t)
        val end1 = toolVisibleEnd(offsets, 1)
        val end2 = toolVisibleEnd(offsets, 2)
        assertEquals(600, end2)
        assertEquals(end1, toolPageEnd(offsets, end1) - ToolPageMaxLines, "第二批恰从第一批末行起（无重叠）")
    }

    @Test
    fun `页数超总量_夹到末尾不越界`() {
        val offsets = toolLineOffsets("a\nb\nc")
        assertEquals(3, toolVisibleEnd(offsets, 9))
        assertEquals(3, toolPageEnd(offsets, 3))
        assertEquals(0, toolVisibleEnd(toolLineOffsets(""), 1), "空文本不产生行")
    }
}
