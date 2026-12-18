package com.mine.mio.core.contentui.render

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.ListItemModel
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettledProseRunTest {
    @get:Rule
    val compose = createComposeRule()

    private fun stableOf(id: String, block: DocumentBlock): StableMarkdownBlock =
        StableMarkdownBlock(signature = id, block = block, stableKey = id)

    private fun para(id: String, text: String): StableMarkdownBlock =
        stableOf(id, DocumentBlock.Paragraph(id, listOf(InlineNode.Text(text))))

    @Test
    fun batchesConsecutiveProseIncludingLinksAroundCodeAndInlineMath() {
        val linkPara = stableOf(
            "p-link",
            DocumentBlock.Paragraph(
                "p-link",
                listOf(InlineNode.Link("https://example.com", listOf(InlineNode.Text("link")))),
            ),
        )
        val mathPara = stableOf(
            "p-math",
            DocumentBlock.Paragraph(
                "p-math",
                listOf(InlineNode.Text("Value "), InlineNode.InlineMath("x^2", 0)),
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
            mathPara,
            para("p4", "Tail one"),
            para("p5", "Tail two"),
        )

        val segments = batchSettledMarkdownBlocks(blocks, htmlEnabled = false)
        assertEquals(5, segments.size)
        assertTrue(segments[0] is MarkdownRenderSegment.ProseRun)
        assertEquals(3, (segments[0] as MarkdownRenderSegment.ProseRun).blocks.size)
        assertTrue(segments[1] is MarkdownRenderSegment.Single)
        assertEquals(3, (segments[1] as MarkdownRenderSegment.Single).index)
        assertTrue(segments[2] is MarkdownRenderSegment.ProseRun)
        assertEquals(3, (segments[2] as MarkdownRenderSegment.ProseRun).blocks.size)
        assertTrue(segments[3] is MarkdownRenderSegment.Single)
        assertEquals(7, (segments[3] as MarkdownRenderSegment.Single).index)
        assertTrue(segments[4] is MarkdownRenderSegment.ProseRun)
        assertEquals(2, (segments[4] as MarkdownRenderSegment.ProseRun).blocks.size)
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

    @Test
    fun chunkSettledProseBlocksSplitsLongRunsIntoFiveParagraphSlicesAndKeepsShortRunsSingle() {
        val eighteen = (1..18).map { i -> para("p$i", "Paragraph $i content") }
        val chunks = chunkSettledProseBlocks(eighteen)
        assertEquals(listOf(5, 5, 5, 3), chunks.map { it.size })
        assertEquals(eighteen.map { it.stableKey }, chunks.flatten().map { it.stableKey })

        val batched = batchSettledMarkdownBlocks(eighteen, htmlEnabled = false)
        assertEquals(4, batched.size)
        assertEquals(
            listOf(5, 5, 5, 3),
            batched.map { (it as MarkdownRenderSegment.ProseRun).blocks.size },
        )

        val three = (1..3).map { i -> para("s$i", "Short $i") }
        val shortChunks = chunkSettledProseBlocks(three)
        assertEquals(1, shortChunks.size)
        assertEquals(3, shortChunks.single().size)

        assertTrue(chunkSettledProseBlocks(emptyList()).isEmpty())
    }

    @Test
    fun settledProseRunContentChunksLongInputIntoSeparateSemanticsNodes() {
        val eighteen = (1..18).map { i -> para("chunk-$i", "Chunked paragraph marker #%02d".format(i)) }
        compose.setContent {
            MioTheme {
                Box(Modifier.width(320.dp)) {
                    SettledProseRunContent(
                        blocks = eighteen,
                        blockGap = 12.dp,
                        htmlEnabled = false,
                    )
                }
            }
        }
        compose.waitForIdle()
        // 18 paragraphs must be split into 4 chunk nodes (5, 5, 5, 3), not one giant concatenated semantics node.
        val matchingNodes = compose.onAllNodesWithText("Chunked paragraph marker #", substring = true)
            .fetchSemanticsNodes()
        assertEquals(4, matchingNodes.size)
        compose.onNodeWithText("Chunked paragraph marker #01", substring = true).assertExists()
        compose.onNodeWithText("Chunked paragraph marker #18", substring = true).assertExists()
    }

    @Test
    fun viewportCullingIncludesVisibleAndBufferedOpsExcludesFarOffscreenAndDrawsAllWhenViewportNull() {
        val viewport = Rect(left = 0f, top = 100f, right = 1080f, bottom = 900f)
        // Node origin at y = -400 -> viewport local Y is [500, 1300]; with 200px buffer -> [300, 1500].
        val window = computeProseCullWindowLocalY(viewportBounds = viewport, originYInWindow = -400f, bufferPx = 200f)
        assertNotNull(window)
        assertEquals(300f, window!!.start, 0.01f)
        assertEquals(1500f, window.endInclusive, 0.01f)

        // Positive: visible op and ops intersecting the 200px buffer are drawn.
        assertTrue(isProseOpVisible(opTopY = 600f, opBottomY = 720f, cullWindowLocalY = window))
        assertTrue(isProseOpVisible(opTopY = 250f, opBottomY = 320f, cullWindowLocalY = window))
        assertTrue(isProseOpVisible(opTopY = 1480f, opBottomY = 1600f, cullWindowLocalY = window))

        // Negative: far offscreen ops above and below the buffered window are culled.
        assertFalse(isProseOpVisible(opTopY = 0f, opBottomY = 299f, cullWindowLocalY = window))
        assertFalse(isProseOpVisible(opTopY = 1501f, opBottomY = 1900f, cullWindowLocalY = window))

        // Null viewport or non-finite origin must safely include every op (selection / screenshot / a11y).
        val nullWindow = computeProseCullWindowLocalY(viewportBounds = null, originYInWindow = -400f)
        assertNull(nullWindow)
        assertTrue(isProseOpVisible(opTopY = 0f, opBottomY = 50f, cullWindowLocalY = nullWindow))
        assertTrue(isProseOpVisible(opTopY = 50_000f, opBottomY = 50_100f, cullWindowLocalY = nullWindow))
        assertNull(computeProseCullWindowLocalY(viewportBounds = viewport, originYInWindow = Float.NaN))
    }

    @Test
    fun viewportRedrawGuardSkipsSteadyBandAndTriggersWhenCulledOpsApproach() {
        val viewport = Rect(left = 0f, top = 0f, right = 1080f, bottom = 800f)
        // When all ops were already recorded, scrolling must never request a redraw.
        assertFalse(
            needsProseRedrawForViewport(
                recordedAll = true,
                recordedTop = Float.NEGATIVE_INFINITY,
                recordedBottom = Float.POSITIVE_INFINITY,
                totalHeightPx = 1200f,
                viewportBounds = viewport,
                originYInWindow = -300f,
            ),
        )
        // Recorded band [300, 1500] already covers viewport [500, 1300] +/- 64px -> no redraw.
        assertFalse(
            needsProseRedrawForViewport(
                recordedAll = false,
                recordedTop = 300f,
                recordedBottom = 1500f,
                totalHeightPx = 3000f,
                viewportBounds = viewport,
                originYInWindow = -500f,
            ),
        )
        // Scrolling further down brings local bottom + 64px past 1500 -> must redraw.
        assertTrue(
            needsProseRedrawForViewport(
                recordedAll = false,
                recordedTop = 300f,
                recordedBottom = 1500f,
                totalHeightPx = 3000f,
                viewportBounds = viewport,
                originYInWindow = -750f,
            ),
        )
        // Completely offscreen chunk beyond prefetch margin -> no redraw yet.
        assertFalse(
            needsProseRedrawForViewport(
                recordedAll = false,
                recordedTop = Float.POSITIVE_INFINITY,
                recordedBottom = Float.NEGATIVE_INFINITY,
                totalHeightPx = 600f,
                viewportBounds = viewport,
                originYInWindow = 1200f,
            ),
        )
    }

    @Test
    fun offscreenChunkEnteringViewportDrawsOnSameFrameWithZeroBlankLag() {
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 1080f, 400f)) }
        val blocks = (1..5).map { i -> para("enter-$i", "Entering paragraph $i " + "word ".repeat(18)) }
        var offsetY by mutableIntStateOf(1_200)
        val observedDraws = mutableListOf<Pair<Int, Int>>()

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalProseCullObserver provides { drawn, total -> observedDraws += drawn to total },
                ) {
                    Box(Modifier.width(320.dp).offset { IntOffset(0, offsetY) }) {
                        SettledProseRunContent(
                            blocks = blocks,
                            blockGap = 12.dp,
                            htmlEnabled = false,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertTrue("Expected initial draw callback while offscreen", observedDraws.isNotEmpty())
        assertEquals("Offscreen chunk must draw 0 ops", 0, observedDraws.last().first)

        // Shift >200px directly into the viewport in a single step and render ONE frame only:
        // synchronous invalidateDraw() inside GlobalPositionAwareModifierNode must draw ops on this same frame.
        observedDraws.clear()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread {
                offsetY = 0
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.onRoot().captureToImage()
        } finally {
            compose.mainClock.autoAdvance = true
        }
        assertTrue(
            "Entering chunk must draw visible ops on every draw of the entering frame (zero 1-frame blank flash): $observedDraws",
            observedDraws.isNotEmpty() && observedDraws.all { it.first > 0 },
        )
    }

    @Test
    fun sameSizeContentColorChangeInsideGraphicsLayerUpdatesRenderedPixels() {
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 1080f, 800f)) }
        val blocks = listOf(
            para("theme-1", "MMMMMMMMMM MMMMMMMMMM MMMMMMMMMM"),
            para("theme-2", "HHHHHHHHHH HHHHHHHHHH HHHHHHHHHH"),
        )
        var textColor by mutableStateOf(Color.Red)

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalContentColor provides textColor,
                ) {
                    Box(
                        Modifier
                            .width(280.dp)
                            .background(Color.White)
                            .graphicsLayer()
                            .testTag("prose-color-target"),
                    ) {
                        SettledProseRunContent(
                            blocks = blocks,
                            blockGap = 8.dp,
                            htmlEnabled = false,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        fun countColorPixels(bmp: android.graphics.Bitmap): Pair<Int, Int> {
            val pixels = IntArray(bmp.width * bmp.height)
            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            var red = 0
            var blue = 0
            for (px in pixels) {
                val r = AndroidColor.red(px)
                val g = AndroidColor.green(px)
                val b = AndroidColor.blue(px)
                if (r > 180 && g < 100 && b < 100) red++
                if (b > 180 && r < 100 && g < 100) blue++
            }
            return red to blue
        }

        val beforeBmp = compose.onNodeWithTag("prose-color-target").captureToImage().asAndroidBitmap()
        val (redBefore, blueBefore) = countColorPixels(beforeBmp)
        assertTrue("Initial render must contain red glyph pixels (red=$redBefore, blue=$blueBefore)", redBefore > 50 && blueBefore == 0)

        // Toggle LocalContentColor at identical bounds & position (Dark <-> Light theme toggle equivalent).
        compose.runOnIdle { textColor = Color.Blue }
        compose.waitForIdle()

        val afterBmp = compose.onNodeWithTag("prose-color-target").captureToImage().asAndroidBitmap()
        assertEquals("Bounds width must stay identical across color change", beforeBmp.width, afterBmp.width)
        assertEquals("Bounds height must stay identical across color change", beforeBmp.height, afterBmp.height)
        val (redAfter, blueAfter) = countColorPixels(afterBmp)
        assertTrue(
            "Same-size color change inside graphicsLayer must invalidate draw and render blue glyphs (red=$redAfter, blue=$blueAfter)",
            blueAfter > 50 && redAfter == 0,
        )
    }
}
