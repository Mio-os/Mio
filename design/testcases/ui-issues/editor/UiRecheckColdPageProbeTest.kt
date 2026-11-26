package com.mine.mio.core.editor.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.text.WindowedTextSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A measurement witness for G04, not an acceptance that the replacement is visually stable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UiRecheckColdPageProbeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun reportsActualColdPlaceholderAndDeliveredPageHeight() {
        val lines = (1..200).map { "cold-page-line-$it" }
        val source = object : WindowedTextSource {
            override val totalBytes = 4096L
            override val encodingName = "UTF-8"
            override val lineCount = lines.size
            override fun readLines(fromLine: Int, toLine: Int) = lines.subList(fromLine, toLine)
            override fun close() = Unit
        }
        var state by mutableStateOf(ReadOnlyViewerUiState(source = source, lineCount = lines.size, loading = false))
        var requested: Triple<Int, Int, Int>? = null
        compose.setContent {
            MioTheme { ReadOnlyTextPage(state, onBack = {}, onLoadPage = { page, from, to -> requested = Triple(page, from, to) }) }
        }
        compose.waitForIdle()
        assertEquals(Triple(0, 0, 200), requested)
        val before = compose.onNodeWithText("…").fetchSemanticsNode().boundsInRoot.height
        assertTrue(before > 0f)
        compose.runOnIdle { state = state.copy(pageCache = mapOf(0 to lines)) }
        compose.waitForIdle()
        val after = compose.onNodeWithText(lines.joinToString("\n")).fetchSemanticsNode().boundsInRoot.height
        println("G04_VISIBLE_BOUNDS_HEIGHT: pending=$before delivered=$after")
        assertTrue("This witness must really expose the small placeholder-to-large-page replacement", after > before)
    }
}
