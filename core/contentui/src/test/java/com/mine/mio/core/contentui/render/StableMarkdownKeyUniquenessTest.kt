package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StableMarkdownKeyUniquenessTest {

    @Test
    fun `同文档出现重复 blockId 时自动生成唯一确定性 stableKey 防重键崩溃`() {
        val blocks = listOf(
            DocumentBlock.Paragraph("dup", listOf(InlineNode.Text("first"))),
            DocumentBlock.Paragraph("unique", listOf(InlineNode.Text("second"))),
            DocumentBlock.Paragraph("dup", listOf(InlineNode.Text("third"))),
            DocumentBlock.Paragraph("dup", listOf(InlineNode.Text("fourth"))),
        )
        val artifact = MarkdownArtifact(emptyList(), blocks)
        val keys = artifact.stableBlocks.map { it.stableKey }

        assertEquals(listOf("dup", "unique", "dup#2", "dup#3"), keys)
        assertEquals(blocks.size, keys.toSet().size)
    }
}
