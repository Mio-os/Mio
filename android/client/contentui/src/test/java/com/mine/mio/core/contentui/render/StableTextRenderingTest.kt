package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StableTextRenderingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun removingReadingViewportRestoresOffscreenTableRowsForSelection() {
        val table = com.mine.mio.core.contentui.document.DocumentBlock.Table(
            "selection-table", emptyList(), (0..99).map { row ->
                com.mine.mio.core.contentui.document.TableRowModel(listOf(
                    com.mine.mio.core.contentui.document.TableCellModel(listOf(
                        com.mine.mio.core.contentui.document.InlineNode.Text("selection-row-$row")))))
            })
        val viewport = ContentViewport().apply { bounds.value = androidx.compose.ui.geometry.Rect(0f, 0f, 320f, 180f) }
        var selecting by mutableStateOf(false)
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalContentViewport provides if (selecting) null else viewport) {
                    MarkdownTable(table, Modifier.width(320.dp))
                }
            }
        }
        compose.waitUntil(10000) { compose.onAllNodesWithText("selection-row-0").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithText("selection-row-99").fetchSemanticsNodes().isEmpty())
        compose.runOnIdle { selecting = true }
        compose.waitUntil(10000) { compose.onAllNodesWithText("selection-row-99").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { selecting = false }
        compose.waitUntil(10000) { compose.onAllNodesWithText("selection-row-99").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun changingColumnCountKeepsThePreviousGeometryInternallyConsistentUntilTheNewTableIsReady() {
        fun table(columns: Int, prefix: String) = com.mine.mio.core.contentui.document.DocumentBlock.Table(
            "column-change", emptyList(), (0..7).map { row ->
                com.mine.mio.core.contentui.document.TableRowModel((0 until columns).map { column ->
                    com.mine.mio.core.contentui.document.TableCellModel(listOf(
                        com.mine.mio.core.contentui.document.InlineNode.Text("$prefix-$row-$column")))
                })
            })
        var source by mutableStateOf(table(2, "old"))
        compose.setContent { MioTheme { MarkdownTable(source, Modifier.width(320.dp)) } }
        compose.waitUntil(10000) { compose.onAllNodesWithText("old-7-1").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { source = table(20, "new") }
        compose.waitUntil(10000) { compose.onAllNodesWithText("new-7-19").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun fiveHundredRowTableReusesOldCellPreparationAndMeasurements() = runBlocking {
        lateinit var environment: TableEnvironment
        lateinit var measurer: TextMeasurer
        compose.setContent {
            MioTheme {
                val paragraph = paragraphEnvironment(false)
                val textMeasurer = rememberTextMeasurer(cacheSize = 32)
                val density = LocalDensity.current
                val resolver = LocalFontFamilyResolver.current
                val direction = LocalLayoutDirection.current
                SideEffect {
                    measurer = textMeasurer
                    environment = TableEnvironment(paragraph, 720, 8, 6, 56, density.density, density.fontScale, resolver, direction)
                }
            }
        }
        compose.waitForIdle()
        val header = (1..8).joinToString("|", "|", "|\n") { "col$it" } + "|---".repeat(8) + "|\n"
        fun source(rows: Int) = header + (1..rows).joinToString("\n") { row ->
            (1..8).joinToString("|", "|", "|") { col -> "row${row.toString().padStart(4, '0')}col$col" }
        }
        fun model(rows: Int) = parseToArtifactCached(source(rows), false).stableBlocks.single().tableModel!!
        val firstModel = model(500)
        val first = TablePreparation.prepare(firstModel, environment, measurer, true, null)
        val measured = TablePreparation.measureStats().misses
        assertSame(first, TablePreparation.prepare(firstModel, environment, measurer, true, null))
        val next = TablePreparation.prepare(model(501), environment, measurer, false, first)
        first.cells.indices.forEach { assertSame(first.cells[it], next.cells[it]) }
        val additional = TablePreparation.measureStats().misses - measured
        assertTrue("Only new cells require geometry: misses=$additional", additional <= 16)
        assertEquals(503, next.tops.size)
        assertArrayEquals(first.widths, next.widths)
    }

    @Test fun appendingTailDoesNotMeasureOrRecordTheFirstStablePieceAgain() {
        val measured = HashMap<Int, Int>()
        val recorded = HashMap<Int, Int>()
        val observer = object : TextWorkObserver {
            override fun measured(start: Int) { measured[start] = (measured[start] ?: 0) + 1 }
            override fun recorded(start: Int) { recorded[start] = (recorded[start] ?: 0) + 1 }
        }
        var source by mutableStateOf("正文 words abc123 ".repeat(350))
        compose.setContent {
            CompositionLocalProvider(LocalTextWorkObserver provides observer, LocalCacheableContent provides false) {
                Box(Modifier.width(320.dp).height(600.dp).verticalScroll(rememberScrollState())) {
                    StableText(AnnotatedString(source), TextStyle(fontSize = 16.sp, lineHeight = 24.sp))
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        val beforeMeasure = measured[0] ?: 0
        val beforeDraw = recorded[0] ?: 0
        assertTrue(beforeMeasure > 0)
        assertTrue(beforeDraw > 0)
        repeat(10) {
            compose.runOnIdle { source += " more words" }
            compose.waitForIdle()
            compose.onRoot().captureToImage()
        }
        assertEquals(beforeMeasure, measured[0])
        assertEquals(beforeDraw, recorded[0])
    }
}
