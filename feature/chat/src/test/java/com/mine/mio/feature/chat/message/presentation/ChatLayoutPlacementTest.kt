package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// These gates observe real Compose measurement/placement. No gesture or screenshot driver.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatLayoutPlacementTest {
    @get:Rule val compose = createComposeRule()
    private val consumer = ConsumerKey("flat-k2", 1L)
    private val key = RowKey("reply", PartKey.Body(0), "body")

    @Test fun sameSizedOldPayloadCannotConfirmUntilTheActualNewPayloadIsPlaced() {
        val bridge = ChatLayoutBridge(consumer)
        recover(bridge)
        var revision by mutableStateOf(8L)
        var viewport: LayoutCoordinates? = null
        val receipts = mutableListOf<LayoutReceipt>()
        compose.setContent {
            Box(Modifier.width(240.dp).height(160.dp).onPlaced { viewport = it }.chatPageLayout(bridge, receipts::add)) {
                BasicText("Unchanged dimensions", Modifier
                    .chatRowPlacement(row(revision), bridge, { viewport })
                    .height(80.dp))
            }
        }
        compose.runOnIdle {
            assertTrue(bridge.isRecoveryPending)
            assertTrue(receipts.isEmpty())
            revision = 10L
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val fact = receipts.single().placedRows.getValue(key)
            assertEquals(10L, fact.actualPayloadRevision)
            assertTrue(fact.bottomPx > fact.topPx)
            assertFalse(bridge.isRecoveryPending)
        }
    }

    @Test fun repeatedRecoveryRequiresFreshPlacementAndRejectsOldPlacedAndDisposeCallbacks() {
        val bridge = ChatLayoutBridge(consumer)
        recover(bridge)
        var viewport: LayoutCoordinates? = null
        val receipts = mutableListOf<LayoutReceipt>()
        compose.setContent {
            Box(Modifier.width(240.dp).height(160.dp).onPlaced { viewport = it }.chatPageLayout(bridge, receipts::add)) {
                BasicText("Same source and same size", Modifier
                    .chatRowPlacement(row(10L), bridge, { viewport }).height(80.dp))
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val old = receipts.single()
            val oldLease = bridge.capturePlacementLease()
            val oldFact = old.placedRows.getValue(key)
            val target = recover(bridge)
            assertTrue(target.recoveryToken != old.recoveryToken)
            assertNull("Old layout cannot satisfy a new recovery", bridge.evaluateLayoutPass(800))
            assertFalse(bridge.reportRowPlaced(oldFact, oldLease))
            assertFalse(bridge.reportRowDisposed(key, oldLease))
            assertNull(bridge.beginLayoutPass(800, oldLease))
            assertTrue(bridge.isRecoveryPending)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals("An unchanged node must remeasure for the new lease", 2, receipts.size)
            val oldLease = bridge.capturePlacementLease()
            val oldFact = receipts.last().placedRows.getValue(key)
            bridge.updateConsumerEpoch(consumer.copy(foregroundEpoch = 2L))
            recover(bridge)
            assertFalse(bridge.reportRowPlaced(oldFact, oldLease))
            assertNull(bridge.evaluateLayoutPass(800))
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(3, receipts.size)
            assertEquals(2L, receipts.last().consumerKey.foregroundEpoch)
        }
    }

    @Test fun measuringAChildWithoutPlacingItDoesNotEmitAReceipt() {
        val bridge = ChatLayoutBridge(consumer)
        recover(bridge)
        var placeChild by mutableStateOf(false)
        var viewport: LayoutCoordinates? = null
        var measuredHeight = 0
        val receipts = mutableListOf<LayoutReceipt>()
        compose.setContent {
            Layout(
                content = {
                    BasicText("Measured before placement", Modifier
                        .chatRowPlacement(row(10L), bridge, { viewport }).height(80.dp))
                },
                modifier = Modifier.width(240.dp).height(160.dp).onPlaced { viewport = it }.chatPageLayout(bridge, receipts::add),
            ) { children, constraints ->
                val child = children.single().measure(constraints.copy(minHeight = 0))
                measuredHeight = child.height
                layout(constraints.maxWidth, constraints.maxHeight) {
                    if (placeChild) child.placeRelative(0, 0)
                }
            }
        }
        compose.runOnIdle {
            assertTrue("The fixture must really measure the withheld row", measuredHeight > 0)
            assertTrue(receipts.isEmpty())
            assertNull(bridge.evaluateLayoutPass(800))
            placeChild = true
        }
        compose.waitForIdle()
        compose.runOnIdle { assertNotNull(receipts.single().placedRows[key]) }
    }

    @Test fun positiveNaturalHeightWithZeroActualPlacedExtentCannotConfirm() {
        val bridge = ChatLayoutBridge(consumer)
        recover(bridge)
        var scale by mutableStateOf(0f)
        var viewport: LayoutCoordinates? = null
        var placed: LayoutCoordinates? = null
        val receipts = mutableListOf<LayoutReceipt>()
        compose.setContent {
            Box(Modifier.width(240.dp).height(160.dp).onPlaced { viewport = it }.chatPageLayout(bridge, receipts::add)) {
                BasicText("Natural content exists", Modifier
                    .graphicsLayer { scaleY = scale }
                    .chatRowPlacement(row(10L), bridge, { viewport })
                    .onPlaced { placed = it }
                    .height((80 + scale.toInt()).dp))
            }
        }
        compose.runOnIdle {
            val actual = checkNotNull(placed)
            val parent = checkNotNull(viewport)
            assertTrue(actual.size.height > 0)
            val top = parent.localPositionOf(actual, Offset.Zero).y
            val bottom = parent.localPositionOf(actual, Offset(0f, actual.size.height.toFloat())).y
            assertEquals("This is a genuinely collapsed placed extent", top, bottom, 0.001f)
            assertTrue(receipts.isEmpty())
            assertTrue(bridge.isRecoveryPending)
            scale = 1f
        }
        compose.waitForIdle()
        compose.runOnIdle { assertFalse(bridge.isRecoveryPending); assertEquals(1, receipts.size) }
    }

    @Test fun anActuallyOffscreenRequiredRowWaitsForItsRealLazyPlacement() {
        val bridge = ChatLayoutBridge(consumer)
        recover(bridge)
        val rows = (0..29).map { index -> row(10L).copy(key = if (index == 0) key else key.copy(blockSlotId = "body-$index")) }
        val list = LazyListState(10)
        var viewport: LayoutCoordinates? = null
        lateinit var scope: CoroutineScope
        val receipts = mutableListOf<LayoutReceipt>()
        compose.setContent {
            scope = rememberCoroutineScope()
            LazyColumn(Modifier.width(240.dp).height(160.dp).onPlaced { viewport = it }.chatPageLayout(bridge, receipts::add), state = list) {
                items(rows, key = { it.key.toString() }) { item ->
                    BasicText(item.key.blockSlotId, Modifier.fillMaxWidth()
                        .chatRowPlacement(item, bridge, { viewport }).height(80.dp))
                }
            }
        }
        compose.runOnIdle {
            assertTrue("Target row must truly be outside the viewport", list.layoutInfo.visibleItemsInfo.none { it.key == key.toString() })
            assertTrue(list.firstVisibleItemIndex > 0)
            assertTrue(receipts.isEmpty())
            assertNull(bridge.evaluateLayoutPass(800))
            scope.launch { list.scrollToItem(0) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(list.layoutInfo.visibleItemsInfo.any { it.key == key.toString() })
            assertNotNull(receipts.single().placedRows[key])
        }
    }

    private fun recover(bridge: ChatLayoutBridge) = bridge.beginRecovery(
        "reply", 1L, 10L, 20, null, false, mapOf(key to 10L),
    )

    private fun row(revision: Long) = ChatRow(
        key, RowContentType.PARAGRAPH, revision, SourceSpan(0, 20),
        GroupDecoration("reply", SurfaceRole.ASSISTANT_BODY, 0, true, true),
        RowPayload.PlainTextPayload("Unchanged dimensions"),
    )
}
