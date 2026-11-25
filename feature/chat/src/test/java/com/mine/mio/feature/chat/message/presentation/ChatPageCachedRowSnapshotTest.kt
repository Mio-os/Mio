package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Remeasurement
import androidx.compose.ui.layout.RemeasurementModifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-mdpi")
class ChatPageCachedRowSnapshotTest {
    @get:Rule val compose = createComposeRule()
    private data class Placement(val key: RowKey, val lease: PlacementLease, val duringPage: Boolean)
    private class ChildRemeasurement : RemeasurementModifier {
        var current: Remeasurement? = null
        var forcedLease: PlacementLease? = null
        override fun onRemeasurementAvailable(remeasurement: Remeasurement) { current = remeasurement }
    }

    @Test fun independentlyPlacedLazyChildCanJoinOnlyTheCurrentLivePageSnapshot() {
        val bridge = ChatLayoutBridge(ConsumerKey("cached-child", 1))
        val original = (0..9).map { index -> ChatRow(RowKey("row-$index", PartKey.Body(0), "body"),
            RowContentType.PARAGRAPH, 1, SourceSpan(0, 4),
            GroupDecoration("row-$index", SurfaceRole.USER_BUBBLE, 0, true, true), RowPayload.PlainTextPayload("body")) }
        var rows by mutableStateOf(original)
        val list = LazyListState(4, 13)
        var viewport: LayoutCoordinates? = null
        var duringPage = false
        val events = mutableListOf<Placement>()
        val receipts = mutableListOf<LayoutReceipt>()
        lateinit var scope: CoroutineScope
        compose.setContent {
            scope = rememberCoroutineScope()
            LazyColumn(state = list, modifier = Modifier.width(240.dp).height(180.dp).onPlaced { viewport = it }
                .chatPageLayout(bridge, { list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key.toString() } }, receipts::add)
                .layout { child, constraints ->
                    val measured = child.measure(constraints)
                    layout(measured.width, measured.height) {
                        duringPage = true
                        try { measured.placeRelative(0, 0) } finally { duringPage = false }
                    }
                }) {
                items(rows, key = { it.key.toString() }) { row ->
                    val gate = remember(row.key, row.payloadRevision) { RowResourceDelivery() }
                    val independent = remember(row.key) { ChildRemeasurement() }
                    val currentLease = bridge.capturePlacementLease()
                    SideEffect {
                        if (bridge.activeTarget?.messageId == row.key.messageId && independent.forcedLease != currentLease) {
                            independent.forcedLease = currentLease
                            // The public Compose owner really measures and places this already
                            // attached child independently before the enclosing page reuses it.
                            independent.current?.forceRemeasure()
                        }
                    }
                    CompositionLocalProvider(LocalRowResourceDelivery provides gate) {
                        Box(Modifier.then(independent).chatRowPlacement(row, bridge, { gate.ready }) { viewport }
                            .onPlaced { events += Placement(row.key, bridge.capturePlacementLease(), duringPage) }) {
                            Box(Modifier.width(240.dp).height(100.dp).rowContentPlaced(row.key to row.payloadRevision))
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        lateinit var lease: PlacementLease
        val target = original[3]
        compose.runOnIdle {
            assertTrue(list.layoutInfo.visibleItemsInfo.any { it.key == original[4].key.toString() })
            rows = original.filterNot { it.key == original[4].key }
            scope.launch {
                list.scrollToItem(3, 0)
                bridge.beginRecovery(target.key.messageId, 1, 1, 4, null, false, mapOf(target.key to 1L))
                lease = bridge.capturePlacementLease()
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue("Target must be in the actual visible Lazy keys", list.layoutInfo.visibleItemsInfo.any { it.key == target.key.toString() })
            assertTrue("The fixture must exercise a real child placement before the enclosing page placement block",
                events.any { it.key == target.key && it.lease == lease && !it.duringPage })
            val receipt = receipts.single()
            assertEquals(lease.recoveryToken, receipt.recoveryToken)
            assertEquals(1L, receipt.placedRows.getValue(target.key).actualPayloadRevision)
            assertTrue(receipt.placedRows.getValue(target.key).naturalHeightPx > 0)
            assertFalse(bridge.isRecoveryPending)
        }
    }
    @Test fun currentVisibleNodeQueryCannotCombineRowsFromDifferentLazyViewports() {
        val bridge = ChatLayoutBridge(ConsumerKey("mixed-visible-pages", 1))
        val rows = (0..1).map { index -> ChatRow(RowKey("visible-$index", PartKey.Body(0), "body"),
            RowContentType.PARAGRAPH, 1, SourceSpan(0, 4),
            GroupDecoration("visible-$index", SurfaceRole.USER_BUBBLE, 0, true, true), RowPayload.PlainTextPayload("body")) }
        bridge.beginRecovery("visible-0", 1, 1, 4, null, false, rows.associate { it.key to 1L })
        val list = LazyListState()
        var viewport: LayoutCoordinates? = null
        lateinit var scope: CoroutineScope
        val placed = mutableSetOf<RowKey>()
        val receipts = mutableListOf<LayoutReceipt>()
        compose.setContent {
            scope = rememberCoroutineScope()
            LazyColumn(state = list, modifier = Modifier.width(240.dp).height(80.dp).onPlaced { viewport = it }
                .chatPageLayout(bridge, { list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key.toString() } }, receipts::add)) {
                items(rows, key = { it.key.toString() }) { row ->
                    Box(Modifier.chatRowPlacement(row, bridge) { viewport }.width(240.dp).height(100.dp)
                        .onPlaced { if (it.size.height > 0) placed += row.key })
                }
            }
        }
        compose.runOnIdle {
            assertTrue(placed.contains(rows[0].key))
            assertTrue(list.layoutInfo.visibleItemsInfo.none { it.key == rows[1].key.toString() })
            assertTrue(receipts.isEmpty())
            scope.launch { list.scrollToItem(1) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue("Both required sources really placed, in different viewports", placed.containsAll(rows.map { it.key }))
            assertTrue(list.layoutInfo.visibleItemsInfo.none { it.key == rows[0].key.toString() })
            assertTrue(list.layoutInfo.visibleItemsInfo.any { it.key == rows[1].key.toString() })
            assertTrue("Live node collection cannot rename the previous viewport's A as a current B-page fact", receipts.isEmpty())
            assertTrue(bridge.isRecoveryPending)
        }
    }

}
