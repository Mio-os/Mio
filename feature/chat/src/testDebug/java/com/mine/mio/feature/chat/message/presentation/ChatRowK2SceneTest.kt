package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 使用与手动入口相同的组件，只调用状态/布局API，不注入点击、长按或手柄动作。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatRowK2SceneTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var scope: CoroutineScope

    private fun show(state: ChatRowK2State) {
        compose.setContent {
            val current = rememberCoroutineScope()
            SideEffect { scope = current }
            MioTheme { Box(Modifier.size(420.dp, 560.dp)) { ChatRowK2Screen(state) } }
        }
        compose.waitForIdle()
    }

    @Test fun homeReadCheckpointSurvivesHiddenGrowthAndRequiresFreshPlacement() {
        val state = ChatRowK2State()
        show(state)
        compose.runOnIdle {
            state.scroll.read()
            scope.launch { state.list.scrollToItem(9, 17) }
        }
        compose.waitForIdle()
        val text = (state.fixture.rows[9].payload as RowPayload.PlainTextPayload).text
        val top = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y
        val revision = state.fixture.rows[9].payloadRevision
        compose.runOnIdle { state.depart() }
        compose.runOnIdle { repeat(4) { state.append() } }
        compose.runOnIdle {
            state.returnToPage()
            assertTrue(state.bridge.isRecoveryPending)
            assertNull(state.receipt)
            assertEquals(revision, state.bridge.activeTarget!!.targetSourceRevision)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertNotNull(state.receipt)
            assertFalse(state.bridge.isRecoveryPending)
            assertFalse(state.scroll.follow.isFollowing)
            assertEquals(revision, state.bridge.activeTarget!!.targetSourceRevision)
            assertTrue(state.receipt!!.placedRows.values.any { it.actualPayloadRevision > revision })
        }
        assertEquals(top, compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y, 1f)
    }

    @Test fun toolGeometryThenLargeBodyUsesExistingAtomicTailPlacementOnFirstNonzeroLayout() {
        val state = ChatRowK2State().also { it.resetScene() }
        show(state)
        compose.runOnIdle { state.requestBottom() }
        compose.waitForIdle()
        compose.runOnIdle { state.append() }
        compose.waitForIdle()
        val key = state.fixture.rows.last().key
        compose.runOnIdle {
            assertTrue(state.scroll.follow.isFollowing)
            val first = state.firstPlacements.getValue(key)
            assertTrue("New body must span viewport: $first", first.bottomPx - first.topPx > first.viewportHeightPx)
            assertTrue("First nonzero placement must intersect viewport", first.bottomPx > 0 && first.topPx < first.viewportHeightPx)
            assertEquals("First visible bottom already at tail", first.viewportHeightPx.toFloat(), first.bottomPx, 1f)
        }
    }

    @Test fun followerHomeReturnResumesAfterRealReceiptAndNewUserBottomInvalidatesOldLease() {
        val state = ChatRowK2State().also { it.resetScene() }
        show(state)
        compose.runOnIdle { state.requestBottom() }
        compose.waitForIdle()
        compose.runOnIdle { state.depart(); state.returnToPage() }
        compose.waitForIdle()
        compose.runOnIdle {
            assertNotNull(state.receipt)
            assertFalse(state.scroll.follow.protectsHomeRead)
            assertTrue(state.scroll.follow.isFollowing)
            val lease = state.bridge.capturePlacementLease()
            state.requestBottom()
            val fact = state.receipt!!.placedRows.values.first()
            assertFalse(state.bridge.reportRowPlaced(fact, lease))
        }
    }

    @Test fun selectionOwnershipSuspendsTailAndInvalidatesEarlierRecoveryLease() {
        val state = ChatRowK2State()
        show(state)
        compose.runOnIdle { state.requestBottom() }
        compose.waitForIdle()
        compose.runOnIdle {
            val lease = state.bridge.capturePlacementLease()
            val row = state.fixture.rows.last()
            state.select(row, IntOffset.Zero, Offset.Unspecified)
            assertFalse(state.scroll.follow.isFollowing)
            assertNotEquals(lease, state.bridge.capturePlacementLease())
        }
        compose.waitForIdle()
        compose.runOnIdle { assertFalse(state.scroll.follow.isFollowing) }
    }
}
