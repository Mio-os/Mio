package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
class VirtualizedMarkdownColumnTest {

    @get:Rule
    val compose = createComposeRule()

    private fun makeParagraphBlocks(count: Int): List<StableMarkdownBlock> =
        (0 until count).map { i ->
            val doc = DocumentBlock.Paragraph(
                blockId = "p-$i",
                inlines = listOf(InlineNode.Text("Block $i sample content")),
            )
            StableMarkdownBlock(signature = "sig-$i", block = doc, stableKey = "p-$i")
        }

    @Test
    fun blockWindowSelectsSmallSubsetWithHysteresisAndImmediateTailGrowth() {
        val count = 251
        val heights = IntArray(count) { 100 }
        val tops = IntArray(count) { it * 110 }

        // Viewport [0, 1000] with 400px overscan -> blocks intersecting [-400, 1400] = 0..12
        val initial = computeVirtualizedBlockWindow(
            tops = tops,
            heights = heights,
            totalCount = count,
            localTop = 0f,
            localBottom = 1000f,
            overscanPx = 400f,
            previous = IntRange.EMPTY,
        )
        assertEquals(0..12, initial)
        assertTrue("window should be tiny compared to 251 blocks", initial.count() < 20)

        // Small scroll to [150, 1150]: visible is 1..10, still strictly inside 0..12 -> hysteresis holds 0..12
        val held = computeVirtualizedBlockWindow(
            tops = tops,
            heights = heights,
            totalCount = count,
            localTop = 150f,
            localBottom = 1150f,
            overscanPx = 400f,
            previous = initial,
        )
        assertEquals(initial, held)

        // At bottom: new streaming block appended at index 251 must enter immediately
        val bottomPrev = computeVirtualizedBlockWindow(
            tops = tops,
            heights = heights,
            totalCount = count,
            localTop = 26_500f,
            localBottom = 27_600f,
            overscanPx = 400f,
            previous = IntRange.EMPTY,
        )
        assertEquals(count - 1, bottomPrev.last)

        val grownCount = count + 1
        val grownHeights = IntArray(grownCount) { 100 }
        val grownTops = IntArray(grownCount) { it * 110 }
        val grown = computeVirtualizedBlockWindow(
            tops = grownTops,
            heights = grownHeights,
            totalCount = grownCount,
            localTop = 26_500f,
            localBottom = 27_600f,
            overscanPx = 400f,
            previous = bottomPrev,
        )
        assertEquals("newly appended tail block inside overscan must mount immediately", grownCount - 1, grown.last)

        // Completely off-screen -> empty window
        val offscreen = computeVirtualizedBlockWindow(
            tops = tops,
            heights = heights,
            totalCount = count,
            localTop = 40_000f,
            localBottom = 41_000f,
            overscanPx = 400f,
            previous = bottomPrev,
        )
        assertTrue(offscreen.isEmpty())
    }

    @Test
    fun codeFenceHeightEstimateMatchesPreviewLineMetrics() {
        val code = (1..20).joinToString("\n") { "const x$it = $it;" }
        val fence = DocumentBlock.CodeFence(blockId = "c-0", language = "js", code = code)
        val source = markdownCodeSource(fence)
        val block = StableMarkdownBlock(signature = "c-sig", block = fence, codeSource = source)
        val estPx = estimateMarkdownBlockHeightPx(block, widthPx = 900, density = Density(2f))
        // 20 lines * 16sp * 2 + 20dp * 2 = 640 + 40 = 680px
        assertTrue("20-line code block estimate ($estPx) should be close to 680px", estPx in 640..740)
    }

    @Test
    fun virtualizedColumnMountsOnlyVisibleSliceAndRecyclesOnScroll() {
        val blocks = makeParagraphBlocks(250)
        val mountedIndices = LinkedHashSet<Int>()
        val viewport = ContentViewport()
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        lateinit var scope: CoroutineScope

        compose.setContent {
            MioTheme {
                listState = rememberLazyListState()
                scope = rememberCoroutineScope()
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { viewport.update(it) },
                ) {
                    item(key = "giant-thinking") {
                        VirtualizedMarkdownColumn(
                            blocks = blocks,
                            visibleCount = blocks.size,
                            gap = 8.dp,
                            viewport = viewport,
                            overscanPx = 300f,
                            modifier = Modifier.fillMaxWidth(),
                        ) { index, _ ->
                            DisposableEffect(index) {
                                mountedIndices += index
                                onDispose { mountedIndices -= index }
                            }
                            Box(Modifier.fillMaxWidth().height(80.dp)) {
                                Text("Block $index")
                            }
                        }
                    }
                }
            }
        }

        compose.waitForIdle()
        // At top of 250-block column: Block 0 is mounted, Block 240 is NOT mounted, active count is small.
        compose.onNodeWithText("Block 0").assertExists()
        assertEquals(0, compose.onAllNodesWithText("Block 240").fetchSemanticsNodes().size)
        assertTrue(
            "Only visible + overscan blocks should be mounted, was ${mountedIndices.size}",
            mountedIndices.size in 5..30,
        )
        assertTrue(0 in mountedIndices)
        assertFalse(240 in mountedIndices)

        // Scroll deep into the 250-block item (past 235 blocks)
        compose.runOnIdle {
            scope.launch {
                listState.scrollToItem(index = 0, scrollOffset = 41_500)
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Block 240").assertExists()
        assertEquals(0, compose.onAllNodesWithText("Block 0").fetchSemanticsNodes().size)
        assertTrue(240 in mountedIndices)
        assertFalse("Top block 0 should be recycled after scrolling far down", 0 in mountedIndices)
        assertTrue(
            "Mounted count near bottom should remain a tiny fraction of 250 blocks, was ${mountedIndices.size}",
            mountedIndices.size in 5..40,
        )
    }

    @Test
    fun reportsPositiveAboveViewportHeightDeltaWhenBlockAboveViewportGrowsPastEstimate() {
        val blocks = makeParagraphBlocks(80)
        val viewport = ContentViewport()
        val reportedDeltas = mutableListOf<Int>()
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        lateinit var scope: CoroutineScope

        compose.setContent {
            MioTheme {
                listState = rememberLazyListState()
                scope = rememberCoroutineScope()
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { viewport.update(it) },
                ) {
                    item(key = "tall-msg") {
                        VirtualizedMarkdownColumn(
                            blocks = blocks,
                            visibleCount = blocks.size,
                            gap = 8.dp,
                            viewport = viewport,
                            overscanPx = 400f,
                            onAboveViewportHeightDelta = { delta -> reportedDeltas += delta },
                            modifier = Modifier.fillMaxWidth(),
                        ) { index, _ ->
                            // Intentionally much taller (200dp = 400px) than 1-line paragraph estimate (~44px)
                            Box(Modifier.fillMaxWidth().height(200.dp)) {
                                Text("TallBlock $index")
                            }
                        }
                    }
                }
            }
        }

        compose.waitForIdle()
        // Jump past the initially measured top batch (~34 blocks * 416px ≈ 14,144px) so unmeasured blocks
        // strictly above localTop (inside top overscan) are measured for the first time and emit aboveDelta > 0.
        compose.runOnIdle {
            scope.launch {
                listState.scrollToItem(index = 0, scrollOffset = 15_000)
            }
        }
        compose.waitForIdle()
        assertTrue(
            "Measuring taller-than-estimated blocks in top overscan should emit positive above-viewport delta: $reportedDeltas",
            reportedDeltas.any { it > 0 },
        )
    }

    @Test
    fun scrollingUpTargetsTailOnFirstFrameAndHeightCacheSurvivesRemount() {
        VirtualizedBlockHeightCache.clear()
        val blocks = makeParagraphBlocks(120)
        val viewport = ContentViewport().apply {
            updateBounds(androidx.compose.ui.geometry.Rect(0f, 0f, 786f, 1600f))
            recordScrollDelta(-200f) // scrolling up toward history -> tail enters first
        }
        val firstComposedIndices = mutableListOf<Int>()
        val show = androidx.compose.runtime.mutableStateOf(true)

        compose.setContent {
            MioTheme {
                if (show.value) {
                    VirtualizedMarkdownColumn(
                        blocks = blocks,
                        visibleCount = blocks.size,
                        gap = 8.dp,
                        viewport = viewport,
                        overscanPx = 400f,
                        modifier = Modifier.fillMaxWidth(),
                    ) { index, _ ->
                        androidx.compose.runtime.SideEffect {
                            firstComposedIndices.add(index)
                        }
                        Box(Modifier.fillMaxWidth().height(90.dp)) {
                            Text("TailFirst $index")
                        }
                    }
                }
            }
        }

        compose.waitForIdle()
        // First subcompose pass (when originY is NaN and scrollDirection < 0) must target the tail, not index 0!
        assertTrue(
            "Upward entry must compose tail blocks (119) on first frame, got ${firstComposedIndices.take(15)}",
            firstComposedIndices.take(40).any { it == 119 },
        )
        // Verify L0 height cache captured real measured heights and survives unmount/remount
        val cachedBeforeUnmount = VirtualizedBlockHeightCache.get(
            VirtualizedBlockHeightCache.keyOf(blocks, blocks.size, 786, 16, Density(2f, 1f)),
        )
        assertTrue("Height cache should be populated after first layout", cachedBeforeUnmount != null)
        assertTrue(
            "Measured height of block 119 should be 180px (90dp @ xhdpi), was ${cachedBeforeUnmount?.heights?.get(119)}",
            cachedBeforeUnmount?.heights?.get(119) == 180,
        )

        // Unmount and remount — height cache persists, and clears on TRIM_MEMORY_BACKGROUND
        compose.runOnUiThread { show.value = false }
        compose.waitForIdle()
        compose.runOnUiThread { show.value = true }
        compose.waitForIdle()
        assertTrue(
            "Height cache should still hold entry after remount",
            VirtualizedBlockHeightCache.get(
                VirtualizedBlockHeightCache.keyOf(blocks, blocks.size, 786, 16, Density(2f, 1f)),
            ) != null,
        )
        ContentRenderMemoryGate.onTrimMemory(40)
        assertTrue(
            "Background trim must clear VirtualizedBlockHeightCache",
            VirtualizedBlockHeightCache.get(
                VirtualizedBlockHeightCache.keyOf(blocks, blocks.size, 786, 16, Density(2f, 1f)),
            ) == null,
        )
    }

    @Test
    fun resetScrollDirectionPreventsStaleUpwardDirectionFromComposingTailFirstOnNewSession() {
        val viewport = ContentViewport().apply {
            updateBounds(androidx.compose.ui.geometry.Rect(0f, 0f, 786f, 1200f))
            recordScrollDelta(-20f) // Previous session scrolled up toward older history
        }
        assertEquals(-1, viewport.scrollDirection)
        viewport.resetScrollDirection()
        assertEquals(0, viewport.scrollDirection)

        val blocks = makeParagraphBlocks(120)
        val firstComposedIndices = mutableListOf<Int>()

        compose.setContent {
            MioTheme {
                VirtualizedMarkdownColumn(
                    blocks = blocks,
                    visibleCount = blocks.size,
                    gap = 8.dp,
                    viewport = viewport,
                    overscanPx = 400f,
                    modifier = Modifier.fillMaxWidth(),
                ) { index, _ ->
                    androidx.compose.runtime.SideEffect {
                        firstComposedIndices.add(index)
                    }
                    Box(Modifier.fillMaxWidth().height(90.dp)) {
                        Text("HeadFirst $index")
                    }
                }
            }
        }

        compose.waitForIdle()
        assertTrue(
            "After resetScrollDirection(), first measure must compose head block 0, got ${firstComposedIndices.take(15)}",
            firstComposedIndices.take(20).any { it == 0 },
        )
        assertTrue(
            "After resetScrollDirection(), first measure must not compose tail block 119, got ${firstComposedIndices.take(15)}",
            firstComposedIndices.none { it == 119 },
        )
    }
}
