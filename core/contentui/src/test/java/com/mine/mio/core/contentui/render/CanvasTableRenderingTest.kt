package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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
class CanvasTableRenderingTest {
    @get:Rule val compose = createComposeRule()

    private fun matrixTable(rows: Int, cols: Int): DocumentBlock.Table = DocumentBlock.Table(
        blockId = "matrix-$rows-$cols",
        alignments = emptyList(),
        rows = (0 until rows).map { r ->
            TableRowModel(
                cells = (0 until cols).map { c ->
                    TableCellModel(listOf(InlineNode.Text("R${r}C${c}")), isHeader = r == 0)
                },
                isHeader = r == 0,
            )
        },
    )

    private fun flatten(node: SemanticsNode): Sequence<SemanticsNode> =
        sequenceOf(node) + node.children.asSequence().flatMap(::flatten)

    @Test
    fun visibleTableColumnsCullsOffscreenWideColumns() {
        val lefts = IntArray(17) { it * 120 }
        val range = visibleTableColumns(lefts, 0f, 680f)
        assertEquals(0..6, range)
        val midRange = visibleTableColumns(lefts, 720f, 1400f)
        assertEquals(5..12, midRange)
        assertTrue(midRange.count() < 16)
    }

    @Test
    fun readingModeRendersMatrixTableAsSingleCanvasNodeAndDrawsCleanly() {
        val table = matrixTable(31, 16)
        val viewport = ContentViewport()
        compose.setContent {
            MioTheme {
                Box(
                    Modifier
                        .width(340.dp)
                        .height(600.dp)
                        .onGloballyPositioned { viewport.update(it) },
                ) {
                    CompositionLocalProvider(LocalContentViewport provides viewport) {
                        MarkdownTable(table = table, htmlEnabled = true)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("R0C0").fetchSemanticsNodes().isNotEmpty()
        }
        val textBearingNodes = flatten(compose.onRoot().fetchSemanticsNode())
            .count { it.config.getOrNull(SemanticsProperties.Text) != null }
        assertEquals("Canvas reading mode must keep the entire 31x16 table in 1 Compose node", 1, textBearingNodes)
        // Exercise the drawBehind Canvas drawText path on real native graphics.
        compose.onRoot().captureToImage()
    }

    @Test
    fun viewportBoundsUpdateDoesNotRecomposeCanvasTable() {
        val table = matrixTable(20, 12)
        val viewport = ContentViewport().apply { bounds.value = Rect(0f, 0f, 680f, 800f) }
        var outerCompositions = 0
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalContentViewport provides viewport) {
                    Box(Modifier.width(340.dp)) {
                        SideEffect { outerCompositions++ }
                        MarkdownTable(table = table, htmlEnabled = true)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("R0C0").fetchSemanticsNodes().isNotEmpty()
        }
        val before = outerCompositions
        compose.runOnIdle { viewport.bounds.value = Rect(0f, 120f, 680f, 920f) }
        compose.waitForIdle()
        compose.runOnIdle { viewport.bounds.value = Rect(0f, 260f, 680f, 1060f) }
        compose.waitForIdle()
        assertEquals("Vertical viewport scroll must not recompose the table host", before, outerCompositions)
    }

    @Test
    fun nestedTableModelForReusesSameTableModelInstanceAcrossRemounts() {
        val table = matrixTable(4, 4)
        val first = TablePreparation.modelFor(table)
        val second = TablePreparation.modelFor(table)
        assertSame(first, second)
    }

    @Test
    fun inlineMathCellInsideCanvasTableRendersOverlayWithoutBreakingCanvasFastPath() {
        val table = DocumentBlock.Table(
            blockId = "math-table",
            alignments = emptyList(),
            rows = listOf(
                TableRowModel(
                    listOf(
                        TableCellModel(listOf(InlineNode.Text("Formula")), isHeader = true),
                        TableCellModel(listOf(InlineNode.InlineMath("x^2 + 1", 0))),
                    ),
                ),
            ),
        )
        val viewport = ContentViewport()
        compose.setContent {
            MioTheme {
                Box(
                    Modifier
                        .width(340.dp)
                        .height(300.dp)
                        .onGloballyPositioned { viewport.update(it) },
                ) {
                    CompositionLocalProvider(LocalContentViewport provides viewport) {
                        MarkdownTable(table = table, htmlEnabled = true)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Formula").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onRoot().captureToImage()
    }

    @Test
    fun scrollingInlineMathTableOutOfViewportInsideLookaheadDoesNotThrow() {
        val table = DocumentBlock.Table(
            blockId = "math-lookahead-scroll",
            alignments = emptyList(),
            rows = (0 until 4).map { r ->
                TableRowModel(
                    listOf(
                        TableCellModel(listOf(InlineNode.Text("Row$r")), isHeader = r == 0),
                        TableCellModel(listOf(InlineNode.InlineMath("x_$r^2 + 1", r))),
                    ),
                    isHeader = r == 0,
                )
            },
        )
        val viewport = ContentViewport().apply { bounds.value = Rect(0f, 0f, 680f, 400f) }
        var widthDp by mutableStateOf(340.dp)
        compose.setContent {
            MioTheme {
                LookaheadScope {
                    CompositionLocalProvider(LocalContentViewport provides viewport) {
                        Box(Modifier.width(widthDp)) {
                            MarkdownTable(table = table, htmlEnabled = true)
                        }
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Row0").fetchSemanticsNodes().isNotEmpty()
        }
        // 同时触发视口滚出（visibleMathIndices 变空）与 Lookahead 重测，验证不再发生 IndexOutOfBoundsException。
        compose.runOnIdle {
            viewport.bounds.value = Rect(0f, 20_000f, 680f, 20_400f)
            widthDp = 336.dp
        }
        compose.waitForIdle()
        compose.runOnIdle {
            viewport.bounds.value = Rect(0f, 0f, 680f, 400f)
            widthDp = 340.dp
        }
        compose.waitForIdle()
    }

    @Test
    fun streamingToFinalTableTransitionNeverDropsToEmptySpacer() {
        // 复现并锁死「流式末帧 → 落库终态重新解析 TableModel + cacheable=true」瞬间不塌缩回 56dp 空白占位。
        val streamingTable = matrixTable(6, 3)
        val finalParsedTable = matrixTable(6, 3) // 独立新对象，模拟落库后重新解析
        val viewport = ContentViewport().apply { bounds.value = Rect(0f, 0f, 680f, 800f) }
        var activeTable by mutableStateOf(streamingTable)
        var cacheable by mutableStateOf(false)
        var remountKey by mutableStateOf(0)
        val observedHeights = mutableListOf<Int>()
        var recording = false

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalCacheableContent provides cacheable,
                ) {
                    androidx.compose.runtime.key(remountKey) {
                        Box(
                            Modifier
                                .width(340.dp)
                                .onGloballyPositioned { coords ->
                                    if (recording) observedHeights += coords.size.height
                                },
                        ) {
                            MarkdownTable(table = activeTable, htmlEnabled = true)
                        }
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("R5C2").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()

        // 1. 原地交接：新解析的 Table 实例 + cacheable=true
        recording = true
        compose.runOnIdle {
            activeTable = finalParsedTable
            cacheable = true
        }
        compose.waitForIdle()

        // 2. 彻底卸载再重挂（模拟 Live 占位切真消息）：必须通过 streamingHandoff 同步命中，绝不掉到 56dp Spacer（xhdpi=112px）
        compose.runOnIdle {
            remountKey = 1
        }
        compose.waitForIdle()

        assertTrue("Expected layout height samples during transition, saw $observedHeights", observedHeights.isNotEmpty())
        val minHeight = observedHeights.min()
        // 6 行表格在 xhdpi 下远高于 56dp（112px）；若出现任何一帧塌缩成 56dp Spacer 占位即判回归失败。
        assertTrue(
            "MarkdownTable collapsed to cold placeholder during streaming->final handoff! heights=$observedHeights",
            minHeight > 160,
        )
    }

    @Test
    fun coldStartNormalTableRendersFullHeightOnFirstFrameWithoutCollapsedSpacer() {
        // 锁定冷启动首帧：无预热缓存的常规表格（≤240 格且无行内公式）必须在第 1 帧就同步完成测量并全高渲染，
        // 绝不得先落 56dp（xhdpi=112px）空框、数帧后再爆开顶飞下方内容。
        val coldTable = DocumentBlock.Table(
            blockId = "cold-start-table-${System.nanoTime()}",
            alignments = emptyList(),
            rows = (0 until 6).map { r ->
                TableRowModel(
                    cells = (0 until 4).map { c ->
                        TableCellModel(listOf(InlineNode.Text("Cold_${System.nanoTime()}_R${r}C${c}")), isHeader = r == 0)
                    },
                    isHeader = r == 0,
                )
            },
        )
        val viewport = ContentViewport().apply { bounds.value = Rect(0f, 0f, 680f, 800f) }
        val observedHeights = mutableListOf<Int>()

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalCacheableContent provides true,
                ) {
                    Box(
                        Modifier
                            .width(340.dp)
                            .onGloballyPositioned { coords ->
                                observedHeights += coords.size.height
                            },
                    ) {
                        MarkdownTable(table = coldTable, htmlEnabled = true)
                    }
                }
            }
        }
        compose.waitForIdle()

        assertTrue("Expected layout height sample on first frame, saw $observedHeights", observedHeights.isNotEmpty())
        assertTrue(
            "Cold MarkdownTable collapsed to 56dp empty box on first frame! heights=$observedHeights",
            observedHeights.first() > 160 && observedHeights.min() > 160,
        )
    }
}
