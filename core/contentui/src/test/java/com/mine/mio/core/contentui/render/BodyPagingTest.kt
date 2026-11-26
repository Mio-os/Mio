package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// [bodyPageEnd] / [bodyVisibleEnd] 单测：单条正文块级分段——块数/字符预算先到为准、超预算单块不拆、多页无重叠、页数超总量夹到末尾。
class BodyPagingTest {

    private fun para(text: String, id: String = "p") = DocumentBlock.Paragraph(id, listOf(InlineNode.Text(text)))

    private fun shortBlocks(count: Int): List<DocumentBlock> =
        List(count) { para("短段落$it", "p$it") }

    @Test
    fun `块数先到_一页正好 20 块`() {
        val nodes = shortBlocks(50)
        val prefix = bodyPrefixChars(nodes)
        assertEquals(BodyPageMaxBlocks, bodyPageEnd(prefix, 0))
        assertEquals(BodyPageMaxBlocks, bodyVisibleEnd(prefix, 1))
    }

    @Test
    fun `字符预算先到_一页装不满 20 块`() {
        val big = "字".repeat(9_000)
        val nodes = List(10) { para(big, "p$it") }
        val prefix = bodyPrefixChars(nodes)
        val end = bodyPageEnd(prefix, 0)
        assertTrue(end < BodyPageMaxBlocks, "预算应先到: $end")
        assertEquals(2, end)
        assertTrue(prefix[end] - prefix[0] <= BodyPageCharBudget)
    }

    @Test
    fun `超预算单块_自成一批不拆`() {
        val huge = para("字".repeat(BodyPageCharBudget + 1), "p0")
        val nodes = listOf(huge, para("a", "p1"), para("b", "p2"))
        val prefix = bodyPrefixChars(nodes)
        assertEquals(1, bodyPageEnd(prefix, 0), "超预算块单独成页，绝不与后继合并")
        assertEquals(1, bodyVisibleEnd(prefix, 1))
        assertEquals(3, bodyVisibleEnd(prefix, 2))
    }

    @Test
    fun `多页累加_无重叠且覆盖全部`() {
        val nodes = shortBlocks(60)
        val prefix = bodyPrefixChars(nodes)
        val end1 = bodyVisibleEnd(prefix, 1)
        val end2 = bodyVisibleEnd(prefix, 2)
        assertEquals(40, end2)
        assertEquals(end1, bodyPageEnd(prefix, end1) - BodyPageMaxBlocks, "第二批恰从第一批末位起（无重叠）")
    }

    @Test
    fun `零文本结构块_按可见行计预算`() {
        val nodes = listOf(para("a", "p0"), DocumentBlock.ThematicBreak("hr1"), para("b", "p2"))
        val prefix = bodyPrefixChars(nodes)
        assertTrue(bodyBlockChars(nodes[1]) > 0, "空文本块也要占预算，否则整页只剩图片/分隔线")
        assertEquals(3, bodyVisibleEnd(prefix, 1))
    }

    @Test
    fun `页数超总量_夹到末尾不越界`() {
        val nodes = shortBlocks(5)
        val prefix = bodyPrefixChars(nodes)
        assertEquals(5, bodyVisibleEnd(prefix, 9))
        assertEquals(5, bodyPageEnd(prefix, 5))
        assertEquals(0, bodyVisibleEnd(IntArray(1), 1), "空正文不产生可见块")
    }
}
