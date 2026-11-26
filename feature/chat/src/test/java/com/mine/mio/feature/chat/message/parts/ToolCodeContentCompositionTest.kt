package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.render.LocalBodyStreaming
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ToolCodeContentCompositionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun updatingTheSameToolKeepsItsReadableResultUntilPreparationCompletes() {
        var body by mutableStateOf("readable")
        val release = CompletableDeferred<Unit>()
        compose.setContent {
            MaterialTheme {
                ToolJsonSection("response", body, documentKey = "call-a/response", sourceFinished = false, load = {
                    if (it != "readable") release.await()
                    it
                })
            }
        }
        awaitText("readable")
        compose.runOnIdle { body = "readable updated" }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithText("readable").fetchSemanticsNodes().size)
        assertFalse(hasText("readable updated"))
        compose.runOnIdle { release.complete(Unit) }
        awaitText("readable updated")
    }

    @Test fun switchingToolsDoesNotShowThePreviousToolsResult() {
        var id by mutableStateOf("call-a")
        val release = CompletableDeferred<Unit>()
        compose.setContent {
            MaterialTheme {
                ToolJsonSection("response", id, documentKey = "$id/response", load = {
                    if (it == "call-b") release.await()
                    it
                })
            }
        }
        awaitText("call-a")
        compose.runOnIdle { id = "call-b" }
        compose.waitForIdle()
        assertFalse(hasText("call-a"))
        compose.runOnIdle { release.complete(Unit) }
        awaitText("call-b")
    }

    @Test fun aLongToolResultHasOneCodePreviewRatherThanAnOuterPagingLayer() {
        val body = (1..1000).joinToString("\n") { "unique-result-line-$it" }
        compose.setContent {
            MaterialTheme {
                // A running outer reply must not disable the tool's normal code preview.
                androidx.compose.runtime.CompositionLocalProvider(LocalBodyStreaming provides true) {
                    ToolJsonSection("response", body, documentKey = "call-long/response", load = { it })
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("unique-result-line-1", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse(hasText("unique-result-line-1000", substring = true))
        assertEquals(1, compose.onAllNodesWithText("unique-result-line-1", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun restoredPendingPreparationKeepsActualGeometryButAnotherToolDoesNotBorrowIt() {
        var mounted by mutableStateOf(true)
        var document by mutableStateOf("geometry-a")
        var release = CompletableDeferred<Unit>().apply { complete(Unit) }
        var height = 0
        val body = (1..12).joinToString("\n") { "geometry line $it" }
        compose.setContent {
            MaterialTheme {
                val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                if (mounted) holder.SaveableStateProvider("tool") {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.onSizeChanged { height = it.height }) {
                        ToolJsonSection("response", body, documentKey = document, load = { release.await(); it })
                    }
                }
            }
        }
        compose.waitUntil(10_000) { hasText("geometry line 12", substring = true) }
        val measured = compose.runOnIdle { height }
        compose.runOnIdle { mounted = false }
        compose.waitForIdle()
        compose.runOnIdle { release = CompletableDeferred(); mounted = true }
        compose.waitForIdle()
        assertTrue("The real preparation is still pending", hasText("格式化中…"))
        assertEquals("Pending restoration must not collapse its previously measured content", measured, height)
        compose.runOnIdle { document = "geometry-b" }
        compose.waitForIdle()
        assertTrue("Another document must not inherit the old placeholder height", height < measured)
        compose.runOnIdle { release.complete(Unit) }
        compose.waitUntil(10_000) { hasText("geometry line 12", substring = true) }
    }

    private fun hasText(text: String, substring: Boolean = false): Boolean =
        compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun awaitText(text: String) {
        compose.waitUntil(10_000) { hasText(text) }
    }
}
