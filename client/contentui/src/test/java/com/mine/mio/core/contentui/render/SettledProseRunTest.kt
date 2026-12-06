package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.ListItemModel
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
class SettledProseRunTest {
    @get:Rule
    val compose = createComposeRule()

    private fun stableOf(id: String, block: DocumentBlock): StableMarkdownBlock =
        StableMarkdownBlock(signature = id, block = block, stableKey = id)

    private fun para(id: String, text: String): StableMarkdownBlock =
        stableOf(id, DocumentBlock.Paragraph(id, listOf(InlineNode.Text(text))))

    @Test
    fun batchesConsecutiveProseAroundCodeAndLinks() {
        val linkPara = stableOf(
            "p-link",
            DocumentBlock.Paragraph(
                "p-link",
                listOf(InlineNode.Link("https://example.com", listOf(InlineNode.Text("link")))),
            ),
        )
        val code = stableOf("c1", DocumentBlock.CodeFence("c1", "kotlin", "val x = 1"))
        val heading = stableOf("h1", DocumentBlock.Heading("h1", 2, listOf(InlineNode.Text("Section"))))
        val divider = stableOf("hr", DocumentBlock.ThematicBreak("hr"))
        val blocks = listOf(
            heading,
            para("p1", "First paragraph"),
            divider,
            code,
            linkPara,
            para("p2", "After link one"),
            para("p3", "After link two"),
        )

        val segments = batchSettledMarkdownBlocks(blocks, htmlEnabled = false)
        assertEquals(4, segments.size)
        assertTrue(segments[0] is MarkdownRenderSegment.ProseRun)
        assertEquals(3, (segments[0] as MarkdownRenderSegment.ProseRun).blocks.size)
        assertTrue(segments[1] is MarkdownRenderSegment.Single)
        assertEquals(3, (segments[1] as MarkdownRenderSegment.Single).index)
        assertTrue(segments[2] is MarkdownRenderSegment.Single)
        assertEquals(4, (segments[2] as MarkdownRenderSegment.Single).index)
        assertTrue(segments[3] is MarkdownRenderSegment.ProseRun)
        assertEquals(2, (segments[3] as MarkdownRenderSegment.ProseRun).blocks.size)
    }

    @Test
    fun standaloneShortParagraphStaysSingleWhileLongFlatListBatches() {
        val singlePara = listOf(para("p1", "Hello"))
        val singleSegs = batchSettledMarkdownBlocks(singlePara, htmlEnabled = false)
        assertEquals(1, singleSegs.size)
        assertTrue(singleSegs[0] is MarkdownRenderSegment.Single)

        val flatList = stableOf(
            "list1",
            DocumentBlock.ListBlock(
                blockId = "list1",
                ordered = false,
                tight = true,
                items = (1..4).map { idx ->
                    ListItemModel(
                        blockId = "li-$idx",
                        ordinal = null,
                        blocks = listOf(DocumentBlock.Paragraph("lip-$idx", listOf(InlineNode.Text("Item $idx")))),
                        s1Span = SourceSpan(0, 0),
                    )
                },
            ),
        )
        val listSegs = batchSettledMarkdownBlocks(listOf(flatList), htmlEnabled = false)
        assertEquals(1, listSegs.size)
        assertTrue(listSegs[0] is MarkdownRenderSegment.ProseRun)
    }

    @Test
    fun proseRunRendersHeadingParagraphQuoteAndListWithSemantics() {
        val blocks = listOf(
            stableOf("h1", DocumentBlock.Heading("h1", 2, listOf(InlineNode.Text("Title Line")))),
            para("p1", "Body paragraph line"),
            stableOf("hr", DocumentBlock.ThematicBreak("hr")),
            stableOf(
                "q1",
                DocumentBlock.Blockquote(
                    "q1",
                    listOf(DocumentBlock.Paragraph("qp1", listOf(InlineNode.Text("Quoted text")))),
                ),
            ),
            stableOf(
                "l1",
                DocumentBlock.ListBlock(
                    blockId = "l1",
                    ordered = true,
                    tight = true,
                    items = listOf(
                        ListItemModel("li1", 1, listOf(DocumentBlock.Paragraph("lp1", listOf(InlineNode.Text("Step one")))), SourceSpan(0, 0)),
                        ListItemModel("li2", 2, listOf(DocumentBlock.Paragraph("lp2", listOf(InlineNode.Text("Step two")))), SourceSpan(0, 0)),
                    ),
                ),
            ),
        )

        compose.setContent {
            MioTheme {
                Box(Modifier.width(320.dp)) {
                    SettledProseRunContent(
                        blocks = blocks,
                        blockGap = 12.dp,
                        htmlEnabled = false,
                    )
                }
            }
        }

        compose.onNodeWithText("Title Line", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Body paragraph line", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Quoted text", substring = true).assertIsDisplayed()
        compose.onNodeWithText("1. Step one", substring = true).assertIsDisplayed()
        compose.onNodeWithText("2. Step two", substring = true).assertIsDisplayed()
    }
}
