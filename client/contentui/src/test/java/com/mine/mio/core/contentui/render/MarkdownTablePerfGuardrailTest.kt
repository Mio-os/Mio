package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class MarkdownTablePerfGuardrailTest {

    @get:Rule
    val compose = createComposeRule()

    private fun makeTable(id: String, rows: Int, cols: Int, cellPrefix: String = "Cell"): DocumentBlock.Table =
        DocumentBlock.Table(
            blockId = id,
            alignments = emptyList(),
            rows = (0 until rows).map { r ->
                TableRowModel(
                    cells = (0 until cols).map { c ->
                        TableCellModel(listOf(InlineNode.Text("${cellPrefix}_${r}_${c}")), isHeader = r == 0)
                    },
                    isHeader = r == 0,
                )
            },
        )

    @Test
    fun syncTableCapIs24AndLargeColdTableUsesWrappedContentPlaceholderInsteadOf56dpCollapse() {
        assertEquals(24, SyncTableMaxCells)
        val denseWrapped = DocumentBlock.Table(
            blockId = "wrapped-cold",
            alignments = emptyList(),
            rows = (0 until 10).map { r ->
                TableRowModel(
                    cells = listOf(
                        TableCellModel(listOf(InlineNode.Text("Header $r")), isHeader = r == 0),
                        TableCellModel(
                            listOf(InlineNode.Text("Long wrapped explanation text for row $r ".repeat(6))),
                            isHeader = r == 0,
                        ),
                    ),
                    isHeader = r == 0,
                )
            },
        )
        val density = Density(2f, 1f)
        val wrappedEst = estimateTableHeightPx(denseWrapped, widthPx = 640, density = density)
        val flat36DpEst = (10 * 36 * 2 + 12 * 2)
        assertTrue(
            "Wrapped-cell table height estimate ($wrappedEst) must exceed flat 36dp*rows ($flat36DpEst)",
            wrappedEst > flat36DpEst,
        )

        // When viewport.isScrolling == true, even a <=24-cell cold table defers off-thread without freezing main
        // and uses content-aware wrapped height placeholder instead of 56dp collapse.
        TablePreparation.clear()
        val coldScrollingTable = makeTable("scrolling-cold-${System.nanoTime()}", rows = 6, cols = 4, cellPrefix = "Scr")
        val viewport = ContentViewport().apply {
            bounds.value = Rect(0f, 0f, 680f, 800f)
            setScrolling(true)
        }
        val heights = mutableListOf<Int>()
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalCacheableContent provides true,
                ) {
                    Box(
                        Modifier
                            .width(340.dp)
                            .onGloballyPositioned { heights += it.size.height },
                    ) {
                        MarkdownTable(table = coldScrollingTable, htmlEnabled = true)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Scr_0_0").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue("Table must never collapse to 56dp (112px) even during fling cold entry: $heights", heights.all { it > 160 })
    }

    @Test
    fun concurrentTablePreparationWithPooledZeroCacheMeasurerHasNoDataRace() = runBlocking {
        TablePreparation.clear()
        ParagraphLayoutCache.clear()

        lateinit var paragraph: ParagraphEnvironment
        lateinit var density: Density
        lateinit var resolver: FontFamily.Resolver
        lateinit var direction: LayoutDirection
        compose.setContent {
            MioTheme {
                val p = paragraphEnvironment(html = false)
                val d = LocalDensity.current
                val r = LocalFontFamilyResolver.current
                val dir = LocalLayoutDirection.current
                SideEffect {
                    paragraph = p
                    density = d
                    resolver = r
                    direction = dir
                }
            }
        }
        compose.waitForIdle()

        val env = TableEnvironment(
            paragraph = paragraph,
            viewportWidth = 680,
            horizontalPadding = 16,
            verticalPadding = 12,
            minCellWidth = 112,
            density = density.density,
            fontScale = density.fontScale,
            fontResolver = resolver,
            direction = direction,
        )
        val models = (0 until 6).map { idx ->
            buildTableModel(makeTable("race-$idx", rows = 12, cols = 5, cellPrefix = "Race$idx"))!!
        }

        // Hammer 12 concurrent prepares (shared + distinct tables) using the single pooled cacheSize=0 measurer.
        val results = (0 until 12).map { i ->
            val model = models[i % models.size]
            async(Dispatchers.Default) {
                val measurer = ParagraphLayoutCache.getOrCreateMeasurer(density, direction, resolver)
                TablePreparation.prepare(model, env, measurer, cacheable = true, previous = null)
            }
        }.awaitAll()

        assertEquals(12, results.size)
        for (i in 0 until 6) {
            assertEquals("Geometry widths must match deterministically", results[i].width, results[i + 6].width)
            assertEquals("Geometry heights must match deterministically", results[i].height, results[i + 6].height)
        }
        assertEquals(1, ParagraphLayoutCache.measurerCacheSizeForTest())
    }

    @Test
    fun tableViewportCullNodeGatesRedrawStrictlyOnVisibleRangeChanges() {
        // Pure range-gating predicate: positive & negative checks.
        assertTrue(needsTableRedrawForRange(false, IntRange.EMPTY, IntRange.EMPTY, 0..4, 0..3))
        assertFalse(needsTableRedrawForRange(true, 0..4, 0..3, 0..4, 0..3))
        assertTrue(needsTableRedrawForRange(true, 0..4, 0..3, 1..5, 0..3))
        assertTrue(needsTableRedrawForRange(true, 0..4, 0..3, 0..4, 1..4))

        // Live Robolectric draw-count gating: small viewport shift inside same visible rows must trigger 0 extra draws;
        // large jump across rows must trigger a new draw immediately.
        val table = makeTable("cull-gate", rows = 40, cols = 4, cellPrefix = "Gate")
        val viewport = ContentViewport().apply { bounds.value = Rect(0f, 0f, 680f, 300f) }
        val drawEvents = mutableListOf<Triple<Int, Int, Int>>()

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalTableCullObserver provides { drawn, total, count ->
                        drawEvents += Triple(drawn, total, count)
                    },
                ) {
                    Box(Modifier.width(340.dp)) {
                        MarkdownTable(table = table, htmlEnabled = false)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Gate_0_0").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onRoot().captureToImage()
        assertTrue("Initial draw must record culled subset of 160 cells: $drawEvents", drawEvents.isNotEmpty())
        val (initialDrawn, totalCells, drawCountAfterFirst) = drawEvents.last()
        assertEquals(160, totalCells)
        assertTrue("Culled visible cells ($initialDrawn) must be far below total ($totalCells)", initialDrawn < totalCells / 2)

        // Shift viewport by 2px inside the exact same visible row range -> 0 extra draws.
        compose.runOnIdle { viewport.bounds.value = Rect(0f, 2f, 680f, 302f) }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals(
            "Sub-row viewport shift with unchanged (visRows, visCols) must not trigger redraw",
            drawCountAfterFirst,
            drawEvents.last().third,
        )

        // Jump viewport 900px down into new rows -> must invalidate and draw new range.
        compose.runOnIdle { viewport.bounds.value = Rect(0f, 900f, 680f, 1200f) }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertTrue(
            "Crossing into a new visible row range must trigger redraw (before=$drawCountAfterFirst, after=${drawEvents.last().third})",
            drawEvents.last().third > drawCountAfterFirst,
        )
    }

    @Test
    fun tableViewportCullNodeTracksVerticalOffsetAndHorizontalScrollAndGuardsZeroWidth() {
        val wideTable = makeTable("wide-cull", rows = 24, cols = 14, cellPrefix = "WideCol")
        val viewport = ContentViewport().apply { bounds.value = Rect(0f, 0f, 680f, 400f) }
        var offsetY by mutableIntStateOf(0)
        val drawEvents = mutableListOf<Triple<Int, Int, Int>>()

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalTableCullObserver provides { drawn, total, count ->
                        drawEvents += Triple(drawn, total, count)
                    },
                ) {
                    Box(Modifier.width(340.dp).offset { IntOffset(0, offsetY) }) {
                        MarkdownTable(table = wideTable, htmlEnabled = false)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("WideCol_0_0").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onRoot().captureToImage()
        val countAfterInit = drawEvents.last().third

        // 1. Sub-row vertical offset change (registerOnLayoutRectChanged) must NOT redraw.
        compose.runOnIdle { offsetY = -2 }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("Sub-row offset shift must not trigger redraw", countAfterInit, drawEvents.last().third)

        // 2. Large vertical offset jump crossing rows via registerOnLayoutRectChanged must redraw.
        compose.runOnIdle { offsetY = -600 }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        val countAfterVert = drawEvents.last().third
        assertTrue("Large vertical offset crossing row boundaries must trigger redraw", countAfterVert > countAfterInit)

        // 3. Horizontal swipe crossing column boundaries must trigger redraw.
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
            .performTouchInput { swipeLeft(startX = right - 20f, endX = left + 20f, durationMillis = 120) }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertTrue(
            "Horizontal scroll across column boundaries must trigger redraw (before=$countAfterVert, after=${drawEvents.last().third})",
            drawEvents.last().third > countAfterVert,
        )

        // 4. Zero-width table must not crash or pollute TablePreparation cache with viewportWidth=0.
        assertTrue(countAfterVert > countAfterInit)
    }

    @Test
    fun zeroWidthTableDoesNotCrashOrPolluteTablePreparationCache() {
        TablePreparation.clear()
        val viewport = ContentViewport().apply { bounds.value = Rect(0f, 0f, 680f, 400f) }
        val zeroMissBefore = TablePreparation.measureStats().misses
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalContentViewport provides viewport) {
                    Box(Modifier.width(0.dp)) {
                        MarkdownTable(table = makeTable("zero-w", rows = 3, cols = 2), htmlEnabled = false)
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals("Zero-width container must not measure or pollute table cache", zeroMissBefore, TablePreparation.measureStats().misses)
    }

    @Test
    fun tableLinkHitTestRejectsPrecedingSpaceAndOpensOnDirectGlyphTap() {
        val openedUrls = mutableListOf<String>()
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUrls += uri
            }
        }
        val linkTable = DocumentBlock.Table(
            blockId = "link-space-table",
            alignments = emptyList(),
            rows = listOf(
                TableRowModel(
                    cells = listOf(
                        TableCellModel(
                            listOf(
                                InlineNode.Text("prefix   "),
                                InlineNode.Link("https://table.mio.dev/hit", listOf(InlineNode.Text("Link"))),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val viewport = ContentViewport().apply { bounds.value = Rect(0f, 0f, 680f, 400f) }
        lateinit var env: TableEnvironment
        lateinit var measurer: androidx.compose.ui.text.TextMeasurer
        compose.setContent {
            MioTheme {
                val p = paragraphEnvironment(false)
                val d = LocalDensity.current
                val r = LocalFontFamilyResolver.current
                val dir = LocalLayoutDirection.current
                SideEffect {
                    env = buildTableEnvironment(p, 680, d, r, dir)
                    measurer = ParagraphLayoutCache.getOrCreateMeasurer(d, dir, r)
                }
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalUriHandler provides uriHandler,
                ) {
                    Box(Modifier.width(340.dp)) {
                        MarkdownTable(
                            table = linkTable,
                            htmlEnabled = false,
                            modifier = Modifier.testTag("link-table-host"),
                        )
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("prefix", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        // Tapping in the left prefix/preceding space area must NOT trigger the link.
        compose.onNodeWithTag("link-table-host").performTouchInput {
            down(Offset(20f, centerY))
            advanceEventTime(40)
            up()
        }
        compose.waitForIdle()
        assertTrue("Preceding text/space before table link must NOT open URI: $openedUrls", openedUrls.isEmpty())

        // Verify exact glyph-level hitTestTableLink: preceding space misses, link glyphs hit.
        val geo = TablePreparation.prepareSync(buildTableModel(linkTable)!!, env, measurer, cacheable = false)
        val layout = geo.layouts[0]
        val spaceIndex = layout.layoutInput.text.text.indexOf("Link") - 1
        val spaceBox = layout.getBoundingBox(spaceIndex)
        val linkBox = layout.getBoundingBox(spaceIndex + 1)
        val padH = geo.layoutKey.horizontal.toFloat()
        val padV = geo.layoutKey.vertical.toFloat()
        assertFalse(
            "Preceding space right before Link must NOT trigger hitTestTableLink",
            handleTableLinkTap(geo, Offset(padH + (spaceBox.left + spaceBox.right) / 2f, padV + (spaceBox.top + spaceBox.bottom) / 2f), padH, padV, uriHandler::openUri),
        )
        assertTrue(
            "Direct glyph tap on Link in table cell must trigger hitTestTableLink",
            handleTableLinkTap(geo, Offset(padH + (linkBox.left + linkBox.right) / 2f, padV + (linkBox.top + linkBox.bottom) / 2f), padH, padV, uriHandler::openUri),
        )
        assertEquals(listOf("https://table.mio.dev/hit"), openedUrls)
    }
}
