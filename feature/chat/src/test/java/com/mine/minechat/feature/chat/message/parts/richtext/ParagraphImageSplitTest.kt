package com.mine.minechat.feature.chat.message.parts.richtext

import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 取 body 下首个块元素（一般 <p>）的子节点列表。 */
private fun paragraphNodes(html: String) = Jsoup.parseBodyFragment(html).body().child(0).childNodes()

/**
 * 段落级 img 切分契约（图文混排提升，B 修复）：img 与文字同段不再被 appendInline 静默吞掉——
 * img 切成独立段升块级图片，行内节点按前后各自成段；无图段落保持单一行内段与原整段渲染一致。
 */
class ParagraphImageSplitTest {

    @Test
    fun `图后紧跟说明同段切成图加行内两段（整图消失现场）`() {
        val segments = paragraphNodes("<p><img src=\"https://a.cn/1.png\"><br>一只可爱的猫</p>").splitByImages()
        assertEquals(2, segments.size)
        assertEquals(ParagraphSegment.Img("https://a.cn/1.png"), segments[0])
        assertTrue(segments[1] is ParagraphSegment.Inline)
    }

    @Test
    fun `文字图文字切成三段且顺序保持`() {
        val segments = paragraphNodes("<p>看 <img src=\"x.png\"> 这个</p>").splitByImages()
        assertEquals(3, segments.size)
        assertTrue(segments[0] is ParagraphSegment.Inline)
        assertEquals(ParagraphSegment.Img("x.png"), segments[1])
        assertTrue(segments[2] is ParagraphSegment.Inline)
    }

    @Test
    fun `纯文本段落返回单一行内段与原节点一致`() {
        val nodes = paragraphNodes("<p>只是 <b>文本</b></p>")
        val segments = nodes.splitByImages()
        assertEquals(1, segments.size)
        assertEquals(nodes, (segments[0] as ParagraphSegment.Inline).nodes)
    }

    @Test
    fun `空src的img不切出留在行内组兜底`() {
        val segments = paragraphNodes("<p>前 <img src=\"  \"> 后</p>").splitByImages()
        assertEquals(1, segments.size)
        assertTrue(segments[0] is ParagraphSegment.Inline)
    }
}
