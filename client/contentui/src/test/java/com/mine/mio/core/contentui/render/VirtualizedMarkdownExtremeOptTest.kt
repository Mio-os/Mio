package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class VirtualizedMarkdownExtremeOptTest {

    @get:Rule
    val compose = createComposeRule()

    private fun stableOf(id: String, block: DocumentBlock): StableMarkdownBlock =
        StableMarkdownBlock(
            signature = id,
            block = block,
            codeSource = (block as? DocumentBlock.CodeFence)?.let(::markdownCodeSource),
            tableModel = (block as? DocumentBlock.Table)?.let(::buildTableModel),
            stableKey = id,
        )

    private fun makeTable(id: String, rows: Int, cols: Int): StableMarkdownBlock = stableOf(
        id,
        DocumentBlock.Table(
            blockId = id,
            alignments = emptyList(),
            rows = (0 until rows).map { r ->
                TableRowModel(
                    cells = (0 until cols).map { c ->
                        TableCellModel(listOf(InlineNode.Text("Cell_${id}_${r}_${c}")), isHeader = r == 0)
                    },
                    isHeader = r == 0,
                )
            },
        ),
    )

    @Test
    fun weightedVirtualizationThresholdResistsStreamingFlipSkipsShortMultiTableAndEngagesHeavy44Blocks() {
        val vpHeightPx = 1600f

        // 1. Streaming crossing weight 38 -> 42 below 48 blocks MUST NOT flip mid-stream.
        assertFalse(
            shouldEngageVirtualization(
                blockCount = 30,
                totalWeight = 38,
                estimatedTotalHeightPx = 4000,
                viewportHeightPx = vpHeightPx,
                hasViewport = true,
                selecting = false,
                bodyStreaming = true,
            ),
        )
        assertFalse(
            shouldEngageVirtualization(
                blockCount = 32,
                totalWeight = 42,
                estimatedTotalHeightPx = 4500,
                viewportHeightPx = vpHeightPx,
                hasViewport = true,
                selecting = false,
                bodyStreaming = true,
            ),
        )

        // 2. Short multi-table (5 small tables -> weight = 40, height < 1.5x viewport) stays non-virtualized!
        val shortTables = (1..5).map { i -> MarkdownRenderSegment.Single(i - 1, makeTable("st-$i", rows = 2, cols = 2)) }
        val shortMetrics = evaluateSegmentsMetrics(shortTables, widthPx = 720, gapPx = 24, density = Density(2f, 1f))
        assertEquals(40, shortMetrics.totalWeight)
        assertTrue("Short 5x2-row tables must be < 1.5x viewport", shortMetrics.estimatedTotalHeightPx < vpHeightPx * 1.5f)
        assertFalse(
            shouldEngageVirtualization(
                blockCount = 5,
                totalWeight = shortMetrics.totalWeight,
                estimatedTotalHeightPx = shortMetrics.estimatedTotalHeightPx,
                viewportHeightPx = vpHeightPx,
                hasViewport = true,
                selecting = false,
                bodyStreaming = false,
            ),
        )

        // 3. Heavy 44-block tall settled message (right below 48!) MUST engage virtualization.
        val heavy44 = buildList {
            var idx = 0
            repeat(4) { t ->
                add(makeTable("ht-$t", rows = 8, cols = 4))
                idx++
                add(stableOf("hc-$t", DocumentBlock.CodeFence("hc-$t", "kotlin", (1..18).joinToString("\n") { "val v$it = $it" })))
                idx++
                add(stableOf("hm-$t", DocumentBlock.MathBlock("hm-$t", "\\begin{pmatrix} a & b \\\\ c & d \\\\ e & f \\end{pmatrix}", t)))
                idx++
                repeat(8) { p ->
                    add(stableOf("hp-$t-$p", DocumentBlock.Paragraph("hp-$t-$p", listOf(InlineNode.Text("Long paragraph $t-$p " + "word ".repeat(14))))))
                    idx++
                }
            }
        }
        assertEquals(44, heavy44.size)
        val segments = batchSettledMarkdownBlocks(heavy44, htmlEnabled = false)
        val heavyMetrics = evaluateSegmentsMetrics(segments, widthPx = 720, gapPx = 24, density = Density(2f, 1f))
        assertTrue("44-block mixed message weight (${heavyMetrics.totalWeight}) must be >= 40", heavyMetrics.totalWeight >= 40)
        assertTrue(
            "44-block mixed message height (${heavyMetrics.estimatedTotalHeightPx}) must exceed 1.5x viewport",
            heavyMetrics.estimatedTotalHeightPx > vpHeightPx * 1.5f,
        )
        assertTrue(
            shouldEngageVirtualization(
                blockCount = heavy44.size,
                totalWeight = heavyMetrics.totalWeight,
                estimatedTotalHeightPx = heavyMetrics.estimatedTotalHeightPx,
                viewportHeightPx = vpHeightPx,
                hasViewport = true,
                selecting = false,
                bodyStreaming = false,
            ),
        )

        // 4. Monotonic latch holds virtualization true once engaged (except while selecting).
        assertTrue(
            shouldEngageVirtualization(
                blockCount = 30,
                totalWeight = 20,
                estimatedTotalHeightPx = 1000,
                viewportHeightPx = vpHeightPx,
                hasViewport = true,
                selecting = false,
                bodyStreaming = true,
                previouslyLatched = true,
            ),
        )
        assertFalse(
            shouldEngageVirtualization(
                blockCount = 60,
                totalWeight = 100,
                estimatedTotalHeightPx = 8000,
                viewportHeightPx = vpHeightPx,
                hasViewport = true,
                selecting = true,
                bodyStreaming = false,
                previouslyLatched = true,
            ),
        )
    }

    @Test
    fun mathBlockEstimatorAccountsForMatricesMultilineAndFractions() {
        val density = Density(2f, 1f)
        val simple = estimateMathBlockHeightPx("E = mc^2", density)
        val matrix3x3 = estimateMathBlockHeightPx(
            "\\begin{pmatrix} a & b & c \\\\ d & e & f \\\\ g & h & i \\end{pmatrix}",
            density,
        )
        val alignedFrac = estimateMathBlockHeightPx(
            "\\begin{aligned} y_1 &= \\frac{a}{b} \\\\ y_2 &= \\sum_{i=1}^{n} x_i \\\\ y_3 &= \\int_0^1 f(x)dx \\end{aligned}",
            density,
        )
        assertEquals(112, simple) // 56dp @ 2x
        assertTrue("3x3 pmatrix ($matrix3x3) must estimate significantly taller than simple ($simple)", matrix3x3 > simple * 1.8)
        assertTrue("3-line aligned frac/sum/int ($alignedFrac) must estimate taller than plain 3x3 matrix ($matrix3x3)", alignedFrac > matrix3x3)
    }

    @Test
    fun typedSlotReusePolicyMatchesOnlySameTypeAndCapsRetentionAtSixPerType() {
        val policy = TypedMarkdownSlotReusePolicy(maxSlotsPerType = 6)

        // Positive & negative type compatibility.
        assertTrue(policy.areCompatible(VirtualSlotId(VirtualSlotType.Table, "t1"), VirtualSlotId(VirtualSlotType.Table, "t9")))
        assertTrue(policy.areCompatible(VirtualSlotId(VirtualSlotType.ProseRun, "p1"), VirtualSlotId(VirtualSlotType.ProseRun, "p2")))
        assertFalse(policy.areCompatible(VirtualSlotId(VirtualSlotType.Table, "t1"), VirtualSlotId(VirtualSlotType.CodeFence, "c1")))
        assertFalse(policy.areCompatible(VirtualSlotId(VirtualSlotType.ProseRun, "p1"), VirtualSlotId(VirtualSlotType.Table, "t1")))
        assertFalse(policy.areCompatible("raw-string", VirtualSlotId(VirtualSlotType.Other, "o1")))

        // Pool retention cap: 10 ProseRun + 8 Table + 2 CodeFence + 1 foreign -> retains 6 + 6 + 2 = 14 slots.
        val candidates = buildList<Any?> {
            repeat(10) { i -> add(VirtualSlotId(VirtualSlotType.ProseRun, "pr-$i")) }
            repeat(8) { i -> add(VirtualSlotId(VirtualSlotType.Table, "tb-$i")) }
            repeat(2) { i -> add(VirtualSlotId(VirtualSlotType.CodeFence, "cf-$i")) }
            add("foreign-slot-id")
        }
        val retained = policy.filterRetainedForTest(candidates)
        assertEquals(14, retained.size)
        val byType = retained.map { (it as VirtualSlotId).type }.groupingBy { it }.eachCount()
        assertEquals(6, byType[VirtualSlotType.ProseRun])
        assertEquals(6, byType[VirtualSlotType.Table])
        assertEquals(2, byType[VirtualSlotType.CodeFence])
    }

    @Test
    fun lookaheadPrewarmerPopulatesTableAndCodeCachesOffMainThreadAndCancelsOnDirectionReversal() = runBlocking {
        TablePreparation.clear()
        CodeBlockLayoutCache.clear()
        ParagraphLayoutCache.clear()

        lateinit var env: PrewarmEnvironment
        compose.setContent {
            MioTheme {
                val captured = rememberPrewarmEnvironment(htmlEnabled = false)
                SideEffect { env = captured }
            }
        }
        compose.waitForIdle()

        val tableBlock = makeTable("pw-table", rows = 8, cols = 4)
        val codeBlock = stableOf("pw-code", DocumentBlock.CodeFence("pw-code", "kotlin", "fun prewarmed() = 42\nval ok = true"))
        val segments = buildList<MarkdownRenderSegment> {
            repeat(6) { i ->
                add(MarkdownRenderSegment.Single(i, stableOf("top-$i", DocumentBlock.Paragraph("top-$i", listOf(InlineNode.Text("Top $i"))))))
            }
            add(MarkdownRenderSegment.Single(6, tableBlock))
            add(MarkdownRenderSegment.Single(7, codeBlock))
            repeat(12) { i ->
                add(MarkdownRenderSegment.Single(8 + i, makeTable("tail-$i", rows = 10, cols = 5)))
            }
        }

        // Verify computePrewarmIndices targets strictly ahead in scrollDirection.
        val fenwick = FenwickHeightIndex().apply {
            reset(IntArray(segments.size) { 300 }, segments.size, newGapPx = 20)
        }
        val downIndices = computePrewarmIndices(
            index = fenwick,
            activeRange = 0..4,
            localTop = 0f,
            localBottom = 1500f,
            viewportHeightPx = 1500f,
            scrollDirection = 1,
        )
        assertTrue("Downward lookahead must include upcoming indices 6 and 7: ${downIndices.toList()}", 6 in downIndices && 7 in downIndices)
        assertTrue("Lookahead must exclude activeRange 0..4", downIndices.none { it in 0..4 })

        val upIndices = computePrewarmIndices(
            index = fenwick,
            activeRange = 12..16,
            localTop = 3800f,
            localBottom = 5300f,
            viewportHeightPx = 1500f,
            scrollDirection = -1,
        )
        assertTrue("Upward lookahead must include preceding indices ordered nearest-first", upIndices.isNotEmpty() && upIndices[0] == 11)
        assertTrue("Upward lookahead must exclude activeRange 12..16", upIndices.none { it in 12..16 })

        // Schedule downward pre-warming and verify TablePreparation + CodeBlockLayoutCache populate off-thread.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val scheduler = MarkdownPrewarmScheduler(scope)
        try {
            scheduler.schedule(segments, intArrayOf(6, 7), widthPx = 680, env = env)
            val deadline = System.currentTimeMillis() + 5_000L
            val tableEnv = env.toTableEnvironment(680)
            val codeSrc = codeBlock.codeSource!!
            val codeKey = CodeBlockLayoutKey(
                language = codeSrc.language,
                preview = codeSrc.preview,
                colors = env.codeColors,
                primaryColor = env.codePrimaryColor,
                density = env.density.density,
                fontScale = env.density.fontScale,
                layoutDirection = env.layoutDirection,
                fontFamilyResolver = env.fontFamilyResolver,
            )
            while (System.currentTimeMillis() < deadline) {
                if (TablePreparation.get(tableBlock.tableModel!!, tableEnv) != null &&
                    CodeBlockLayoutCache.get(codeKey) != null
                ) break
                delay(15)
            }
            assertNotNull("Prewarmer must populate TablePreparation cache", TablePreparation.get(tableBlock.tableModel!!, tableEnv))
            assertNotNull("Prewarmer must populate CodeBlockLayoutCache", CodeBlockLayoutCache.get(codeKey))

            // Reverse fling direction: schedule heavy tail tables (8..19) then immediately reverse to (0..2).
            scheduler.schedule(segments, (8..19).toList().toIntArray(), widthPx = 680, env = env)
            scheduler.schedule(segments, intArrayOf(0, 1, 2), widthPx = 680, env = env)
            assertTrue(
                "Reversing fling direction must cancel stale out-of-band prewarm jobs",
                scheduler.cancelledJobCountForTest() > 0,
            )
        } finally {
            scheduler.cancelAll()
            scope.cancel()
        }
    }

    @Test
    fun upwardScrollEntryOnMixedBatchedSegmentsTargetsTailWithStableHeightDelta() {
        VirtualizedBlockHeightCache.clear()
        val blocks = buildList {
            repeat(6) { section ->
                add(makeTable("up-t-$section", rows = 4, cols = 3))
                add(stableOf("up-m-$section", DocumentBlock.MathBlock("up-m-$section", "\\begin{pmatrix} 1 & 2 \\\\ 3 & 4 \\\\ 5 & 6 \\end{pmatrix}", section)))
                add(stableOf("up-c-$section", DocumentBlock.CodeFence("up-c-$section", "kotlin", (1..8).joinToString("\n") { "val x$it = $it" })))
                repeat(4) { p ->
                    add(stableOf("up-p-$section-$p", DocumentBlock.Paragraph("up-p-$section-$p", listOf(InlineNode.Text("Upward section $section para $p")))))
                }
            }
        }
        val segments = batchSettledMarkdownBlocks(blocks, htmlEnabled = false)
        assertTrue("Batched segments (${segments.size}) must be much smaller than raw blocks (${blocks.size})", segments.size < blocks.size)

        val viewport = ContentViewport().apply {
            updateBounds(Rect(0f, 0f, 786f, 1600f))
            recordScrollDelta(-240f) // scrolling up toward older history
        }
        val composedSegIndices = mutableListOf<Int>()
        val reportedDeltas = mutableListOf<Int>()

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalContentViewport provides viewport) {
                    VirtualizedMarkdownSegmentsColumn(
                        segments = segments,
                        gap = 12.dp,
                        viewport = viewport,
                        htmlEnabled = false,
                        onAboveViewportHeightDelta = { reportedDeltas += it },
                        modifier = Modifier.fillMaxWidth(),
                    ) { seg ->
                        val segIdx = segments.indexOf(seg)
                        SideEffect { composedSegIndices += segIdx }
                        when (seg) {
                            is MarkdownRenderSegment.ProseRun -> SettledProseRunContent(seg, 12.dp, htmlEnabled = false)
                            is MarkdownRenderSegment.Single -> StableMarkdownBlockContent(seg.block, null, htmlEnabled = false)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        assertTrue(
            "Upward scroll entry must compose the last segment (${segments.lastIndex}) immediately, saw $composedSegIndices",
            segments.lastIndex in composedSegIndices,
        )
        // With upgraded content-aware Table & MathBlock estimates, initial upward-entry above-viewport deltas stay bounded.
        val totalAbsDelta = reportedDeltas.sumOf { kotlin.math.abs(it) }
        assertTrue(
            "Upward-scroll above-viewport height delta ($totalAbsDelta px) should stay bounded: $reportedDeltas",
            totalAbsDelta < 400,
        )
    }

    @Test
    fun lookaheadScopeStillPopulatesHeightCacheAndValidatesMiddleMeasuredSignatures() {
        VirtualizedBlockHeightCache.clear()
        val blocks = (0 until 60).map { i ->
            stableOf("lh-$i", DocumentBlock.Paragraph("lh-$i", listOf(InlineNode.Text("Lookahead item $i"))))
        }
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 786f, 1600f)) }
        var mounted by mutableStateOf(true)

        compose.setContent {
            MioTheme {
                if (mounted) {
                    LookaheadScope {
                        VirtualizedMarkdownColumn(
                            blocks = blocks,
                            visibleCount = blocks.size,
                            gap = 8.dp,
                            viewport = viewport,
                            modifier = Modifier.fillMaxWidth(),
                        ) { _, b ->
                            Box(Modifier.fillMaxWidth().height(60.dp)) {
                                StableMarkdownBlockContent(b, null, htmlEnabled = false)
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        val cacheKey = VirtualizedBlockHeightCache.keyOf(blocks, blocks.size, 786, 16, Density(2f, 1f), htmlEnabled = false)
        val entry = VirtualizedBlockHeightCache.get(cacheKey)
        assertNotNull("LookaheadScope must NOT bypass VirtualizedBlockHeightCache binding", entry)
        assertEquals("Measured height of block 0 must be persisted into height cache", 120, entry!!.heights[0])
        assertEquals("lh-0", entry.measuredSignatures[0])

        // Poison middle entry #10 with stale signature and verify validation invalidates stale height on remount.
        compose.runOnIdle {
            mounted = false
            entry.heights[10] = 9999
            entry.measuredSignatures[10] = "stale-sig-v0"
        }
        compose.waitForIdle()
        compose.runOnIdle { mounted = true }
        compose.waitForIdle()
        assertTrue(
            "Stale middle measuredSignature must be recomputed instead of keeping poisoned 9999px height",
            entry.heights[10] < 500,
        )
    }

    @Test
    fun typedSlotReuseResetsHorizontalScrollAndNeverLeaksSemanticsAcrossTablesCodeAndProse() {
        val segments = buildList<MarkdownRenderSegment> {
            // Top trio: wide Table A, wide CodeFence A, ProseRun A
            add(MarkdownRenderSegment.Single(0, makeTable("tbl-A", rows = 4, cols = 12)))
            add(MarkdownRenderSegment.Single(1, stableOf("code-A", DocumentBlock.CodeFence("code-A", "kotlin", "val longA = \"" + "A".repeat(120) + "\""))))
            val proseA = listOf(
                stableOf("pa1", DocumentBlock.Paragraph("pa1", listOf(InlineNode.Text("PROSE_ALPHA_ONE")))),
                stableOf("pa2", DocumentBlock.Paragraph("pa2", listOf(InlineNode.Text("PROSE_ALPHA_TWO")))),
            )
            addAll(batchSettledMarkdownBlocks(proseA, htmlEnabled = false))
            // Tall spacer filler so top trio recycles completely into TypedMarkdownSlotReusePolicy pool
            repeat(28) { i ->
                add(
                    MarkdownRenderSegment.Single(
                        10 + i,
                        stableOf("fill-$i", DocumentBlock.CodeFence("fill-$i", "txt", (1..12).joinToString("\n") { "filler $i line $it" })),
                    ),
                )
            }
            // Bottom trio reusing slots: wide Table B, wide CodeFence B, ProseRun B
            add(MarkdownRenderSegment.Single(50, makeTable("tbl-B", rows = 4, cols = 12)))
            add(MarkdownRenderSegment.Single(51, stableOf("code-B", DocumentBlock.CodeFence("code-B", "kotlin", "val longB = \"" + "B".repeat(120) + "\""))))
            val proseB = listOf(
                stableOf("pb1", DocumentBlock.Paragraph("pb1", listOf(InlineNode.Text("PROSE_BETA_ONE")))),
                stableOf("pb2", DocumentBlock.Paragraph("pb2", listOf(InlineNode.Text("PROSE_BETA_TWO")))),
            )
            addAll(batchSettledMarkdownBlocks(proseB, htmlEnabled = false))
        }

        val viewport = ContentViewport()
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        lateinit var scope: CoroutineScope
        compose.setContent {
            MioTheme {
                listState = rememberLazyListState()
                scope = rememberCoroutineScope()
                CompositionLocalProvider(LocalContentViewport provides viewport) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().onGloballyPositioned { viewport.update(it) },
                    ) {
                        item(key = "reuse-test") {
                            VirtualizedMarkdownSegmentsColumn(
                                segments = segments,
                                gap = 12.dp,
                                viewport = viewport,
                                htmlEnabled = false,
                                overscanPx = 200f,
                                modifier = Modifier.fillMaxWidth(),
                            ) { seg ->
                                when (seg) {
                                    is MarkdownRenderSegment.ProseRun -> SettledProseRunContent(seg, 12.dp, htmlEnabled = false)
                                    is MarkdownRenderSegment.Single -> StableMarkdownBlockContent(seg.block, null, htmlEnabled = false)
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Cell_tbl-A_0_0").fetchSemanticsNodes().isNotEmpty()
        }
        // Horizontally scroll Table A so its ScrollState becomes > 0.
        val hScrollMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        val firstHScroll = compose.onAllNodes(hScrollMatcher)[0]
        firstHScroll.performTouchInput { swipeLeft(startX = right - 20f, endX = left + 20f, durationMillis = 120) }
        compose.waitForIdle()
        assertTrue(
            "Table A must have scrolled horizontally before recycling",
            firstHScroll.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value() > 0f,
        )

        // Scroll far down so A slots recycle and B slots mount using reused LayoutNodes.
        compose.runOnIdle { scope.launch { listState.scrollToItem(0, 30_000) } }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Cell_tbl-B_0_0").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(compose.onAllNodesWithText("PROSE_BETA_ONE", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals("Recycled Table A semantics must not leak", 0, compose.onAllNodesWithText("Cell_tbl-A_0_0").fetchSemanticsNodes().size)
        assertEquals("Recycled Prose A semantics must not leak", 0, compose.onAllNodesWithText("PROSE_ALPHA_ONE", substring = true).fetchSemanticsNodes().size)
        val bottomScrollValues = compose.onAllNodes(hScrollMatcher).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.HorizontalScrollAxisRange].value() }
        assertTrue("Reused Table B / Code B slots must start cleanly at scrollX=0f: $bottomScrollValues", bottomScrollValues.all { it == 0f })
    }

    @Test
    fun endToEndPrewarmHitsZeroExtraMissesWhenMountingRealComposeTableCodeProseAndFormattedParagraph() = runBlocking {
        TablePreparation.clear()
        CodeBlockLayoutCache.clear()
        CodeBlockLayoutCache.resetMeasureCountForTest()
        ParagraphLayoutCache.clear()
        RichInlineCache.clear()

        val tableBlock = makeTable("e2e-table", rows = 8, cols = 4) // 32 cells > SyncTableMaxCells(24)
        val codeBlock = stableOf("e2e-code", DocumentBlock.CodeFence("e2e-code", "kotlin", "fun e2ePrewarm(): Int = 123"))
        val proseSeg = batchSettledMarkdownBlocks(
            listOf(
                stableOf("e2e-p1", DocumentBlock.Paragraph("e2e-p1", listOf(InlineNode.Text("Prewarmed prose line one")))),
                stableOf("e2e-p2", DocumentBlock.Paragraph("e2e-p2", listOf(InlineNode.Text("Prewarmed prose line two")))),
            ),
            htmlEnabled = false,
        ).single()
        val formattedPara = stableOf(
            "e2e-fmt",
            DocumentBlock.Paragraph(
                "e2e-fmt",
                listOf(
                    InlineNode.Strong(listOf(InlineNode.Text("Bold"))),
                    InlineNode.Text(" "),
                    InlineNode.CodeSpan("token"),
                ),
            ),
        )
        val prewarmSegments = listOf(
            MarkdownRenderSegment.Single(0, tableBlock),
            MarkdownRenderSegment.Single(1, codeBlock),
            proseSeg,
            MarkdownRenderSegment.Single(4, formattedPara),
        )

        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 680f, 1200f)) }
        var showMounted by mutableStateOf(false)
        lateinit var capturedEnv: PrewarmEnvironment

        compose.setContent {
            MioTheme {
                // Intentionally set ProvideTextStyle color != LocalContentColor to verify RichInlineCache key parity.
                ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(color = Color.Magenta)) {
                    CompositionLocalProvider(
                        LocalContentViewport provides viewport,
                        LocalAvailableContentWidthPx provides 680,
                    ) {
                        val env = rememberPrewarmEnvironment(htmlEnabled = false)
                        SideEffect { capturedEnv = env }
                        if (showMounted) {
                            Column(Modifier.width(340.dp)) {
                                MarkdownTable(tableBlock.block as DocumentBlock.Table, precomputedModel = tableBlock.tableModel)
                                MarkdownCodeBlock(codeBlock.codeSource!!)
                                SettledProseRunContent(proseSeg as MarkdownRenderSegment.ProseRun, 12.dp, htmlEnabled = false)
                                StableMarkdownBlockContent(formattedPara, null, htmlEnabled = false)
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // 1. Prewarm all 4 segments off-thread via MarkdownPrewarmScheduler.
        val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val scheduler = MarkdownPrewarmScheduler(bgScope)
        try {
            scheduler.schedule(prewarmSegments, intArrayOf(0, 1, 2, 3), widthPx = 680, env = capturedEnv)
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline && scheduler.activeJobCountForTest() > 0) {
                delay(15)
            }
            // Re-scheduling identical targets under identical env must skip redundant launches via completedKeys.
            val launchesAfterFirst = scheduler.launchedJobCountForTest()
            scheduler.schedule(prewarmSegments, intArrayOf(0, 1, 2, 3), widthPx = 680, env = capturedEnv)
            assertEquals("Completed prewarm keys must not re-launch redundant coroutines", launchesAfterFirst, scheduler.launchedJobCountForTest())
        } finally {
            scheduler.cancelAll()
            bgScope.cancel()
        }

        val tableMissesBeforeMount = TablePreparation.measureStats().misses
        val codeMeasuresBeforeMount = CodeBlockLayoutCache.measureCountForTest()
        val paraMissesBeforeMount = ParagraphLayoutCache.cacheStatsForTest().misses
        assertTrue("Prewarm must have populated TablePreparation", tableMissesBeforeMount > 0)
        assertEquals("Prewarm must have measured CodeBlock exactly once", 1, codeMeasuresBeforeMount)

        // 2. Mount real Compose widgets and assert ZERO additional cache misses across Table, Code, and Prose/Paragraph!
        compose.runOnIdle { showMounted = true }
        compose.waitForIdle()

        assertTrue(compose.onAllNodesWithText("Cell_e2e-table_0_0").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("Prewarmed prose line one", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals("Mounted MarkdownTable must hit pre-warmed geometry with 0 extra cell misses", tableMissesBeforeMount, TablePreparation.measureStats().misses)
        assertEquals("Mounted MarkdownCodeBlock must hit pre-warmed layout with 0 extra measures", codeMeasuresBeforeMount, CodeBlockLayoutCache.measureCountForTest())
        assertEquals("Mounted ProseRun + formatted Paragraph must hit pre-warmed ParagraphLayoutCache with 0 extra misses", paraMissesBeforeMount, ParagraphLayoutCache.cacheStatsForTest().misses)
    }

    @Test
    fun proseAndFewCodeBlocksMessageBelow48BlocksEngagesVirtualizationAndChunksLongCodeBlocks() {
        val vpHeightPx = 1600f
        val prosePlusFourCodes = buildList {
            repeat(4) { section ->
                repeat(6) { p ->
                    add(
                        stableOf(
                            "pc-$section-$p",
                            DocumentBlock.Paragraph(
                                "pc-$section-$p",
                                listOf(InlineNode.Text("Detailed explanation paragraph $section-$p " + "token ".repeat(22))),
                            ),
                        ),
                    )
                }
                add(
                    stableOf(
                        "cf-$section",
                        DocumentBlock.CodeFence(
                            "cf-$section",
                            "kotlin",
                            (1..28).joinToString("\n") { "fun helper_${section}_$it() = $it * 2" },
                        ),
                    ),
                )
            }
        }
        assertEquals(28, prosePlusFourCodes.size) // < VirtualizeMinBlocks (48), zero tables/math
        val batched = batchSettledMarkdownBlocks(prosePlusFourCodes, htmlEnabled = false)
        assertTrue("Batched segments (${batched.size}) must be fewer than raw blocks", batched.size < prosePlusFourCodes.size)
        val metrics = evaluateSegmentsMetrics(batched, widthPx = 720, gapPx = 24, density = Density(2f, 1f))
        assertTrue("Batched prose + 4 code blocks weight (${metrics.totalWeight}) must reach >= 40", metrics.totalWeight >= 40)
        assertTrue("Batched prose + 4 code blocks height (${metrics.estimatedTotalHeightPx}) must exceed 1.5x viewport", metrics.estimatedTotalHeightPx > vpHeightPx * 1.5f)
        assertTrue(
            shouldEngageVirtualization(
                blockCount = prosePlusFourCodes.size,
                totalWeight = metrics.totalWeight,
                estimatedTotalHeightPx = metrics.estimatedTotalHeightPx,
                viewportHeightPx = vpHeightPx,
                hasViewport = true,
                selecting = false,
                bodyStreaming = false,
            ),
        )
    }
}
