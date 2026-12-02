package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.document.InlineNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 段落级 InlineImage 切分契约单测：图切成独立段升块级图片，行内节点按前后各自成段；无图段落保持单一行内段。
class ParagraphImageSplitTest {

    @Test
    fun `图后紧跟说明同段切成图加行内两段（整图消失现场）`() {
        val nodes = listOf(
            InlineNode.InlineImage("https://a.cn/1.png", ""),
            InlineNode.LineBreak(hard = true),
            InlineNode.Text("一只可爱的猫"),
        )
        val segments = nodes.splitByImages()
        assertEquals(2, segments.size)
        assertEquals(ParagraphSegment.Img("https://a.cn/1.png"), segments[0])
        assertTrue(segments[1] is ParagraphSegment.Inline)
    }

    @Test
    fun `文字图文字切成三段且顺序保持`() {
        val nodes = listOf(
            InlineNode.Text("看 "),
            InlineNode.InlineImage("x.png", ""),
            InlineNode.Text(" 这个"),
        )
        val segments = nodes.splitByImages()
        assertEquals(3, segments.size)
        assertTrue(segments[0] is ParagraphSegment.Inline)
        assertEquals(ParagraphSegment.Img("x.png"), segments[1])
        assertTrue(segments[2] is ParagraphSegment.Inline)
    }

    @Test
    fun `纯文本段落返回单一行内段与原节点一致`() {
        val nodes = listOf(InlineNode.Text("只是 "), InlineNode.Strong(listOf(InlineNode.Text("文本"))))
        val segments = nodes.splitByImages()
        assertEquals(1, segments.size)
        assertEquals(nodes, (segments[0] as ParagraphSegment.Inline).nodes)
    }

    @Test
    fun `空src的img不切出留在行内组兜底`() {
        val nodes = listOf(
            InlineNode.Text("前 "),
            InlineNode.InlineImage("  ", ""),
            InlineNode.Text(" 后"),
        )
        val segments = nodes.splitByImages()
        assertEquals(1, segments.size)
        assertTrue(segments[0] is ParagraphSegment.Inline)
    }
}
