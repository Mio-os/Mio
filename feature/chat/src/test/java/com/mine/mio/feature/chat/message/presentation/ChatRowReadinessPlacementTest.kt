package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.streamContentSize
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatRowReadinessPlacementTest {
    @get:Rule val compose = createComposeRule()
    private val consumer = ConsumerKey("ready-placement", 1)
    private val key = RowKey("message", PartKey.Body(0), "body")
    private val row = ChatRow(key, RowContentType.PARAGRAPH, 10, SourceSpan(0, 6),
        GroupDecoration("message", SurfaceRole.ASSISTANT_BODY, 0, true, true), RowPayload.PlainTextPayload("source"))

    @Test fun freshCallbackAndFalseToFalseDependencyChangesDoNotRequestOrInvalidateGeometry() {
        val bridge = ChatLayoutBridge(consumer)
        val pageOwner = Any()
        var requests = 0
        bridge.attachPage(pageOwner) { requests++ }
        val oldDependency = mutableIntStateOf(0)
        val nextDependency = mutableIntStateOf(0)
        var dependency by mutableStateOf(oldDependency)
        var generation by mutableIntStateOf(0)
        var viewport: LayoutCoordinates? = null
        var placements = 0
        var measurements = 0
        val viewportPlaced: (LayoutCoordinates) -> Unit = { viewport = it }
        val rowPlaced: (LayoutCoordinates) -> Unit = { placements++ }
        val measurementObserver = Modifier.layout { child, constraints ->
            measurements++
            val placeable = child.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
        }
        compose.setContent {
            val captured = dependency
            val version = generation
            Box(Modifier.width(240.dp).height(160.dp).onPlaced(viewportPlaced)) {
                BasicText("source", Modifier.chatRowPlacement(row, bridge,
                    ready = { version >= 0 && captured.intValue >= 2 }, viewport = { viewport })
                    .then(measurementObserver).onPlaced(rowPlaced).height(80.dp))
            }
        }
        compose.waitForIdle()
        val firstPlacements = placements
        val firstMeasurements = measurements
        assertTrue(firstPlacements > 0)
        assertTrue(firstMeasurements > 0)
        assertEquals(0, requests)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { generation++ }
            repeat(3) { frame() }
            assertEquals("a new callback is not a geometry event", 0, requests)
            assertEquals("callback-only update must not place the row", firstPlacements, placements)
            assertEquals("callback-only update must not measure the row", firstMeasurements, measurements)
            compose.runOnUiThread { oldDependency.intValue = 1 }
            repeat(3) { frame() }
            assertEquals("observed false -> false is not a geometry event", 0, requests)
            assertEquals("false -> false must not place the row", firstPlacements, placements)
            assertEquals("false -> false must not measure the row", firstMeasurements, measurements)
            compose.runOnUiThread { dependency = nextDependency }
            repeat(3) { frame() }
            assertEquals(0, requests)
            assertEquals(firstPlacements, placements)
            assertEquals(firstMeasurements, measurements)
            compose.runOnUiThread { oldDependency.intValue = 2 }
            repeat(3) { frame() }
            assertEquals("the updated callback must stop observing the old dependency", 0, requests)
            assertEquals(firstMeasurements, measurements)
            compose.runOnUiThread { nextDependency.intValue = 2 }
            compose.waitUntil(10_000) { frame(); requests > 0 }
            assertEquals("only the actual false -> true transition requests placement", 1, requests)
            assertTrue(placements > firstPlacements)
            assertTrue(measurements > firstMeasurements)
        } finally {
            compose.mainClock.autoAdvance = true
            bridge.detachPage(pageOwner)
        }
    }

    @Test fun sameHeightResourceBecomingReadyRequiresARealNewPagePlacementReceipt() {
        val bridge = ChatLayoutBridge(consumer)
        bridge.beginRecovery("message", 1, 10, 6, null, false, mapOf(key to 10L))
        bridge.onPresentationPublished(10)
        val delivery = RowResourceDelivery()
        var sourceReady by mutableStateOf(false)
        var viewport: LayoutCoordinates? = null
        var placements = 0
        var actualHeight = 0
        val receipts = mutableListOf<LayoutReceipt>()
        val viewportPlaced: (LayoutCoordinates) -> Unit = { viewport = it }
        val rowPlaced: (LayoutCoordinates) -> Unit = { placements++; actualHeight = it.size.height }
        compose.setContent {
            CompositionLocalProvider(LocalRowResourceDelivery provides delivery) {
                Box(Modifier.width(240.dp).height(160.dp).onPlaced(viewportPlaced).chatPageLayout(bridge, receipts::add)) {
                    Box(Modifier.chatRowPlacement(row, bridge, { delivery.ready }, { viewport })
                        .onPlaced(rowPlaced)) {
                        Box(Modifier.streamContentSize("same source", sourceReady).width(120.dp).height(80.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        val before = placements
        val height = actualHeight
        assertTrue(height > 0)
        assertFalse(delivery.ready)
        assertTrue(receipts.isEmpty())
        assertTrue(bridge.isRecoveryPending)
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { sourceReady = true }
            compose.waitUntil(10_000) { frame(); receipts.isNotEmpty() }
            assertEquals("resource completion keeps the same physical height", height, actualHeight)
            assertTrue("the ready resource must really place again", placements > before)
            val fact = receipts.single().placedRows.getValue(key)
            assertEquals(10L, fact.actualPayloadRevision)
            assertEquals(height, fact.naturalHeightPx)
            assertTrue(fact.bottomPx > fact.topPx)
            assertTrue(delivery.ready)
            assertFalse(bridge.isRecoveryPending)
        } finally { compose.mainClock.autoAdvance = true }
    }

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }
}
