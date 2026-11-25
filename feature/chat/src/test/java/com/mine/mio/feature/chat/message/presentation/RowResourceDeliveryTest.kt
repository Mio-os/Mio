package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.LocalStreamForeground
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.ToolJsonSection
import com.mine.mio.feature.chat.message.streamContentSize
import kotlinx.coroutines.CompletableDeferred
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
class RowResourceDeliveryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun coldJsonLabelCannotAcknowledgeTheRowBeforeRealSourceDelivery() {
        val delivery = RowResourceDelivery()
        val formatted = CompletableDeferred<String>()
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalRowResourceDelivery provides delivery) {
                    Box(Modifier.width(320.dp)) {
                        ToolJsonSection("Result", "COLD_RESOURCE_RESULT", load = { formatted.await() })
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { assertFalse(delivery.ready) }
        compose.runOnIdle { formatted.complete("COLD_RESOURCE_RESULT") }
        compose.waitUntil(10_000) {
            delivery.ready && compose.onAllNodesWithText("COLD_RESOURCE_RESULT", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().any { it.layoutInfo.isPlaced && it.boundsInRoot.height > 0f }
        }
        compose.runOnIdle { assertTrue(delivery.ready) }
    }

    @Test fun equalHeightReplacementNeedsItsOwnPlacementAndOldTicketCannotReleaseTheNewSource() {
        val delivery = RowResourceDelivery()
        var source by mutableStateOf("old")
        val placements = mutableListOf<String>()
        val compositionReady = mutableListOf<Pair<String, Boolean>>()
        compose.setContent {
            CompositionLocalProvider(LocalRowResourceDelivery provides delivery) {
                val current = source
                val modifier = Modifier.streamContentSize(current)
                SideEffect { compositionReady += current to delivery.ready }
                Box(modifier.width(100.dp).height(40.dp).onPlaced { placements += current })
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(delivery.ready); source = "new" }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue("new source must not be ready in composition before placement", compositionReady.any { it.first == "new" && !it.second })
            assertTrue("same height replacement must really place again", "new" in placements)
            assertTrue(delivery.ready)
            val slot = Any()
            val old = delivery.register(slot, "old async", ready = false)
            val current = delivery.register(slot, "new async", ready = false)
            old.reportReady(true)
            old.dispose()
            assertFalse("late old source must not release its replacement", delivery.ready)
            current.reportReady(true)
            assertTrue(delivery.ready)
            current.dispose()
        }
    }

    @Test fun sourceReadyDoesNotAcknowledgeAnimatedGeometryUntilActualHeightReachesNaturalHeight() {
        val delivery = RowResourceDelivery()
        val foreground = mutableStateOf<Any?>(Any())
        var height by mutableStateOf(40.dp)
        var actualHeight = 0
        var naturalHeight = 0
        var targetHeight = 0
        compose.setContent {
            val density = LocalDensity.current
            targetHeight = with(density) { 200.dp.roundToPx() }
            CompositionLocalProvider(LocalRowResourceDelivery provides delivery,
                LocalStreamForeground provides foreground, LocalBodyStreaming provides true) {
                Box(Modifier.onGloballyPositioned { actualHeight = it.size.height }
                    .streamContentSize("same prepared source", sourceReady = true).width(100.dp).height(height)
                    .onPlaced { naturalHeight = it.size.height })
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(delivery.ready) }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { height = 200.dp }
            compose.waitUntil(10_000) {
                Snapshot.sendApplyNotifications()
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                naturalHeight == targetHeight
            }
            assertTrue("animation must have actual height below natural target", actualHeight < targetHeight)
            compose.runOnIdle {
                assertEquals("the actual child must already have its new natural height", targetHeight, naturalHeight)
                assertFalse("actual=$actualHeight natural=$naturalHeight", delivery.ready)
            }
            compose.mainClock.advanceTimeBy(1500)
            compose.waitForIdle()
            compose.runOnIdle {
                assertEquals(targetHeight, actualHeight)
                assertTrue(delivery.ready)
            }
        } finally { compose.mainClock.autoAdvance = true }
    }
}
