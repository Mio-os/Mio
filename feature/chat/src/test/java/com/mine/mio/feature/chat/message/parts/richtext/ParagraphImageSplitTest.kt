package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.feature.chat.message.document.*
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Test the actual compiler output, not the retired DOM renderer's split helper.
class ParagraphImageSplitTest {
    @Test fun `图片后紧跟说明_HTML和Markdown都保留实际图片与后文`() {
        for (source in listOf("<p><img src=\"https://a.cn/1.png\"><br>一只可爱的猫</p>", "![猫](https://a.cn/1.png)\n一只可爱的猫")) {
            val doc = compile(source)
            assertEquals(2, doc.blocks.size)
            assertEquals("https://a.cn/1.png", (doc.blocks[0] as DocumentBlock.ImageBlock).src)
            assertTrue(inlinesSelectionText((doc.blocks[1] as DocumentBlock.Paragraph).inlines).endsWith("一只可爱的猫"))
        }
    }

    @Test fun `文字图文字分成真实三块并保留顺序与样式`() {
        for (source in listOf("<p><b>看</b> <img src=\"x.png\" alt=\"排除alt\"> 这个</p>", "**看** ![排除alt](x.png) 这个")) {
            val doc = compile(source)
            assertEquals(3, doc.blocks.size)
            val before = doc.blocks[0] as DocumentBlock.Paragraph
            val image = doc.blocks[1] as DocumentBlock.ImageBlock
            val after = doc.blocks[2] as DocumentBlock.Paragraph
            assertEquals("看 ", inlinesSelectionText(before.inlines))
            assertTrue(before.inlines.any { it is InlineNode.Strong })
            assertEquals("x.png", image.src)
            assertEquals(" 这个", inlinesSelectionText(after.inlines))
            assertTrue("排除alt" !in documentSelectionText(doc), "Images remain absent from canonical selection")
            assertTrue(!image.s1Span.isEmpty, "Actual image source range must not be lost")
        }
    }

    @Test fun `纯文字仍是单个段落不拆块`() {
        val doc = compile("<p>只是 <b>文本</b></p>")
        assertEquals(1, doc.blocks.size)
        assertEquals("只是 文本", inlinesSelectionText((doc.blocks.single() as DocumentBlock.Paragraph).inlines))
    }

    @Test fun `空图片来源不产生不可加载图片块`() {
        val doc = compile("<p>前 <img src=\"  \"> 后</p>")
        assertTrue(doc.blocks.none { it is DocumentBlock.ImageBlock })
        assertEquals(1, doc.blocks.size)
        assertTrue(documentSelectionText(doc).startsWith("前"))
        assertTrue(documentSelectionText(doc).endsWith("后"))
    }

    private fun compile(source: String) = ChatDocumentCompiler.compileCold(
        DocumentId("images", "message", PartKey.Body(0)), SourceStamp(1, 1, CompletionMode.TERMINAL),
        DisplayOptions(htmlEnabled = true), source,
    )
}
