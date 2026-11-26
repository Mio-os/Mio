package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Checks committed text/layout continuity, not pixels, GPU output or every thread schedule. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkdownContinuityLayoutTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var root: RootForTest
    private var source by mutableStateOf("UNCHANGED_PREFIX\n\n")
    private var streaming by mutableStateOf(true)
    private var frameIndex = 0
    private var prefixY = 0f
    private var neighbourY = 0f

    @Test fun partialTableListAndLateReferenceKeepReadablePrefixAndNeighbour() {
        replay(listOf(
            "| TABLE_HEADER | Value |\n", "| --- | --- |\n", "| TABLE_CELL | ready |\n\n",
            "- first\n", "- second\n\n", "[REFERENCE_LABEL][late]\n\n",
            "> [late]: https://example.invalid/target\n\n", "FINAL_SENTINEL",
        ), intArrayOf(1, 3, 0, 1))
        assertTrue(parseToArtifactCached(source, true).blocks.any { it is DocumentBlock.Table })
    }

    @Test fun htmlAndFormulaPreparationCannotBlankThePreviouslyReadablePrefix() {
        replay(listOf(
            "<div><p>HTML_VALUE", " with <strong>format</strong></p>", "</div>\n\n",
            "Inline ${'$'}a", "+b${'$'} remains.\n\n", "${'$'}${'$'}\nx^2", "+y^2\n${'$'}${'$'}\n\n",
            "FINAL_SENTINEL",
        ), intArrayOf(0, 2, 5, 1))
        assertTrue(parseToArtifactCached(source, true).blocks.any { it is DocumentBlock.MathBlock })
    }

    @Test fun cacheEvictionAndSameSourceTerminalRepairRetainReadableContent() {
        replay(listOf("```kotlin\n", "val value = ", "123\n", "// FINAL_SENTINEL"),
            intArrayOf(2, 0, 4), evict = true)
        assertTrue(parseToArtifactCached(source, true).blocks.any { it is DocumentBlock.CodeFence })
    }

    private fun replay(chunks: List<String>, cadence: IntArray, evict: Boolean = false) {
        compose.setContent {
            val view = LocalView.current as RootForTest
            SideEffect { root = view }
            MioTheme {
                Box(Modifier.width(360.dp).height(760.dp)) {
                    Column {
                        BasicText("UNCHANGED_NEIGHBOUR")
                        CompositionLocalProvider(LocalBodyStreaming provides streaming) {
                            MarkdownText(source, latexEnabled = true, htmlEnabled = true, paginate = false)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.waitUntil(10000) { compose.runOnUiThread { placedSemantics(root).textEvidence("UNCHANGED_PREFIX").fullyWithinClip } }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread {
                val nodes = placedSemantics(root)
                val prefix = nodes.textEvidence("UNCHANGED_PREFIX")
                val neighbour = nodes.textEvidence("UNCHANGED_NEIGHBOUR")
                assertTrue("The initial prefix must actually have text layout", prefix.fullyWithinClip)
                prefixY = checkNotNull(prefix.glyphBounds).top
                neighbourY = checkNotNull(neighbour.glyphBounds).top
            }
            chunks.forEachIndexed { index, chunk ->
                compose.runOnUiThread {
                    if (evict && index == 1) MarkdownParseCache.clearForTest()
                    source += chunk
                }
                repeat(cadence[index % cadence.size]) { frame() }
            }
            compose.waitUntil(15_000) {
                frame()
                compose.runOnUiThread { placedSemantics(root).textEvidence("FINAL_SENTINEL").present }
            }
            val terminalSource = source
            compose.runOnUiThread { streaming = false }
            repeat(55) { frame() }
            assertEquals("Terminal delivery must not require another token", terminalSource, source)
            assertTrue(frameIndex > 55)
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        frameIndex++
        compose.runOnUiThread {
            val nodes = placedSemantics(root)
            for ((marker, expectedY) in listOf("UNCHANGED_PREFIX" to prefixY, "UNCHANGED_NEIGHBOUR" to neighbourY)) {
                val evidence = nodes.textEvidence(marker)
                assertTrue("Frame $frameIndex lost readable $marker", evidence.fullyWithinClip)
                assertEquals("Frame $frameIndex moved unchanged $marker", expectedY, checkNotNull(evidence.glyphBounds).top, 1f)
            }
        }
    }
}
