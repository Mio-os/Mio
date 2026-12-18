package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.ContentViewport
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import com.mine.mio.core.contentui.render.LocalContentViewport
import com.mine.mio.core.contentui.render.VirtualizeMinBlocks
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.BodyReadPositions
import com.mine.mio.feature.chat.message.LocalReadPart
import com.mine.mio.feature.chat.message.LocalReadPositions
import com.mine.mio.feature.chat.message.ReadPart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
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
class MarkdownTextWeightedVirtualizationTest {

    @get:Rule
    val compose = createComposeRule()

    private fun buildHeavy44BlockMarkdown(): String = buildString {
        repeat(4) { section ->
            append("## Section_$section\n\n")
            append("Opening paragraph S${section}_P0 with [Reference](https://mio.dev/s$section) and detailed explanation.\n\n")
            append("- Nested L1_$section\n  - Nested L2_$section\n    - Nested L3_$section\n\n")
            append("> Outer quote $section\n> > Inner quote $section\n\n")
            append("| Metric_$section | Value | Notes |\n| --- | --- | --- |\n")
            repeat(6) { r ->
                append("| Row_${section}_$r | ${r * 10}ms | Detailed benchmark row $r |\n")
            }
            append("\n```kotlin\n")
            repeat(12) { line -> append("val metric_${section}_$line = $line * 2\n") }
            append("```\n\n")
            append("\$\$\n\\begin{pmatrix} a_$section & b_$section \\\\ c_$section & d_$section \\end{pmatrix}\n\$\$\n\n")
            repeat(4) { p ->
                append("Trailing prose S${section}_T$p " + "content ".repeat(14) + "\n\n")
            }
        }
    }

    @Test
    fun heavySettledMessageBelow48BlocksEngagesBatchedSegmentVirtualizationAndPreservesReadOrdinal() {
        val markdown = buildHeavy44BlockMarkdown()
        val artifact = parseToArtifactCached(markdown, latex = true)
        assertTrue(
            "Fixture must stay below VirtualizeMinBlocks ($VirtualizeMinBlocks) to test weighted threshold, was ${artifact.stableBlocks.size}",
            artifact.stableBlocks.size in 30 until VirtualizeMinBlocks,
        )

        val viewport = ContentViewport()
        val readPositions = BodyReadPositions()
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState
        lateinit var scope: CoroutineScope

        compose.setContent {
            MioTheme {
                listState = rememberLazyListState()
                scope = rememberCoroutineScope()
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalBodyStreaming provides false,
                    LocalReadPositions provides readPositions,
                    LocalReadPart provides ReadPart("msg-heavy-44", 0),
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned {
                                viewport.update(it)
                                readPositions.viewport = it
                            },
                    ) {
                        item(key = "msg-heavy-44") {
                            MarkdownText(
                                content = markdown,
                                preparedArtifact = artifact,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // Top section is mounted, far bottom section S3_T3 is virtualized out on initial top entry.
        assertTrue(compose.onAllNodesWithText("Section_0", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(
            "Heavy 44-block message must engage virtualization so far-offscreen tail S3_T3 is not mounted",
            0,
            compose.onAllNodesWithText("S3_T3", substring = true).fetchSemanticsNodes().size,
        )
        // LocalReadOrdinal / trackReadBlock must still capture reading position cleanly on batched ProseRun/Single.
        val capturedTop = compose.runOnUiThread { readPositions.capture("msg-heavy-44", viewportTop = 40) }
        assertNotNull("trackReadBlock must register placed blocks inside VirtualizedMarkdownSegmentsColumn", capturedTop)

        // Scroll to bottom -> tail S3_T3 mounts and top Section_0 recycles cleanly.
        compose.runOnIdle {
            scope.launch { listState.scrollToItem(0, 12_000) }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("S3_T3", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals(0, compose.onAllNodesWithText("Section_0", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun shortMultiTableMessageStaysNonVirtualizedAndMountsAllTablesImmediately() {
        val shortMultiTable = (1..5).joinToString("\n\n") { i ->
            "| K$i | V$i |\n| --- | --- |\n| ShortTable_$i | ok |"
        }
        val artifact = parseToArtifactCached(shortMultiTable, latex = false)
        assertEquals(5, artifact.stableBlocks.size)
        val viewport = ContentViewport()

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalBodyStreaming provides false,
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { viewport.update(it) },
                    ) {
                        item(key = "short-multi-table") {
                            MarkdownText(
                                content = shortMultiTable,
                                preparedArtifact = artifact,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("ShortTable_1", substring = true).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("ShortTable_5", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun streamingMessageCrossingWeightThresholdDoesNotMidStreamModeFlipOrDropTopBlocks() {
        val markdown = buildHeavy44BlockMarkdown()
        val half = markdown.substring(0, markdown.indexOf("## Section_2"))
        var current by mutableStateOf(half)
        var streaming by mutableStateOf(true)
        val viewport = ContentViewport()

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalBodyStreaming provides streaming,
                    LocalReadPart provides ReadPart("msg-stream-44", 0),
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { viewport.update(it) },
                    ) {
                        item(key = "msg-stream-44") {
                            MarkdownText(
                                content = current,
                                preparedArtifact = parseToArtifactCached(current, latex = true, cacheResult = false),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Section_0", substring = true).fetchSemanticsNodes().isNotEmpty())

        // Crossing weight 38 -> 42+ while streaming stays non-virtualized (no mid-stream mode flip).
        compose.runOnIdle { current = markdown }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Section_0", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("S3_T3", substring = true).fetchSemanticsNodes().isNotEmpty())

        // Transitioning streaming true -> false on the same live-started <48-block message must NOT post-stream
        // mode-flip into SubcomposeLayout and tear down already-mounted top/bottom blocks.
        compose.runOnIdle { streaming = false }
        compose.waitForIdle()
        assertTrue(
            "Top block Section_0 must stay mounted across streaming true->false completion without mode-flip",
            compose.onAllNodesWithText("Section_0", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "Tail block S3_T3 must stay mounted across streaming true->false completion without mode-flip",
            compose.onAllNodesWithText("S3_T3", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
