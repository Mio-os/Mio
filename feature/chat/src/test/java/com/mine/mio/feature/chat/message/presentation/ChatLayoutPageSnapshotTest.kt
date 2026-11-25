package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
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

// Real page placement cycles reject stale row aggregation; explicit source remapping is a separate contract.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatLayoutPageSnapshotTest {
    @get:Rule val compose = createComposeRule()
    private val consumer = ConsumerKey("geometry-audit", 1L)
    private val keyA = RowKey("message", PartKey.Body(0), "a")
    private val keyB = keyA.copy(blockSlotId = "b")

    @Test fun requiredRowsFromDifferentPlacementPassesMustNotBeCombined() {
        val bridge = ChatLayoutBridge(consumer)
        bridge.beginRecovery("message", 1L, 10L, 100, null, false, mapOf(keyA to 10L, keyB to 10L))
        bridge.onPresentationPublished(10L)
        var secondPass by mutableStateOf(false)
        var viewport: LayoutCoordinates? = null
        val receipts = mutableListOf<LayoutReceipt>()
        val placedThisPass = mutableListOf<RowKey>()
        compose.setContent {
            Layout(
                content = {
                    BasicText("A", Modifier.chatRowPlacement(row(keyA), bridge, { viewport }).height(40.dp))
                    BasicText("B", Modifier.chatRowPlacement(row(keyB), bridge, { viewport }).height(40.dp))
                },
                modifier = Modifier.width(240.dp).height(160.dp).onPlaced { viewport = it }.chatPageLayout(bridge) { receipts += it },
            ) { children, constraints ->
                val measured = children.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placedThisPass.clear()
                    // Both rows stay composed and measured; ordinary conditional placement
                    // changes which row is actually placed, without disposing either node.
                    if (secondPass) {
                        measured[1].placeRelative(0, measured[0].height)
                        placedThisPass += keyB
                    } else {
                        measured[0].placeRelative(0, 0)
                        placedThisPass += keyA
                    }
                }
            }
        }
        compose.runOnIdle {
            assertEquals(listOf(keyA), placedThisPass)
            assertTrue(receipts.isEmpty())
            assertTrue(bridge.isRecoveryPending)
            secondPass = true
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals("Only B is actually placed in the current pass", listOf(keyB), placedThisPass)
            println("K2_STALE_PLACEMENT|current=$placedThisPass|receipt=${bridge.lastConfirmedReceipt}")
            assertNull("A's old geometry must not complete B's new pass", bridge.lastConfirmedReceipt)
            assertTrue(bridge.isRecoveryPending)
        }
    }

    @Test fun explicitMergeRemapWaitsForTheNewRowAndKeepsTheFixedSourceCheckpoint() {
        val bridge = ChatLayoutBridge(consumer)
        val oldSecond = keyA.copy(blockSlotId = "old-second")
        val anchor = ReadAnchor("message", PartKey.Body(0), "a", SourceSpan(25, 26), viewportOffsetPx = 12)
        val target = bridge.beginRecovery("message", 1L, 10L, 100, anchor, false,
            mapOf(keyA to 10L, oldSecond to 10L))
        bridge.onPresentationPublished(10L)
        var merged by mutableStateOf(false)
        var viewport: LayoutCoordinates? = null
        val receipts = mutableListOf<LayoutReceipt>()
        compose.setContent {
            Box(Modifier.width(240.dp).height(160.dp).onPlaced { viewport = it }.chatPageLayout(bridge) { receipts += it }) {
                val actual = row(if (merged) keyB else keyA)
                BasicText("x".repeat(100), Modifier.chatRowPlacement(actual, bridge, { viewport }).height(80.dp))
            }
        }
        compose.runOnIdle {
            assertTrue(receipts.isEmpty())
            assertTrue(bridge.isRecoveryPending)
            bridge.remapRequiredRows(target.recoveryToken, mapOf(keyB to 10L))
            assertNull("Changing a requirement is not placement", bridge.evaluateLayoutPass(800))
            merged = true
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val receipt = receipts.single()
            assertEquals(setOf(keyB), receipt.requiredRows)
            assertNotNull(receipt.placedRows[keyB])
            assertEquals(target, bridge.activeTarget)
            assertEquals(10L, bridge.activeTarget!!.targetSourceRevision)
            assertEquals(100, bridge.activeTarget!!.targetS1Length)
            assertEquals(SourceSpan(25, 26), bridge.activeTarget!!.readAnchor!!.s1Span)
            assertFalse(bridge.isRecoveryPending)
        }
    }

    private fun row(key: RowKey) = ChatRow(
        key, RowContentType.PARAGRAPH, 10L, SourceSpan(0, 100),
        GroupDecoration("message", SurfaceRole.ASSISTANT_BODY, 0, true, true),
        RowPayload.PlainTextPayload("x".repeat(100)),
    )
}
