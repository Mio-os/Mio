package com.mine.mio.feature.chat.message.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatPageReadIntentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun realUserOwnedMovementMustInvalidatePendingPageRecovery() {
        val state = ChatRowK2State()
        lateinit var scope: CoroutineScope
        compose.setContent {
            val current = rememberCoroutineScope()
            SideEffect { scope = current }
            MioTheme { Box(Modifier.size(420.dp, 560.dp)) { ChatRowK2Screen(state) } }
        }
        compose.runOnIdle {
            state.scroll.read()
            scope.launch { state.list.scrollToItem(9, 17) }
        }
        compose.waitForIdle()
        lateinit var lease: PlacementLease
        var beforeIndex = 0
        var beforeOffset = 0
        compose.runOnIdle {
            val row = state.fixture.rows[9]
            // Legal pending projection: the old face is placed while revision 2 is not ready.
            state.bridge.beginRecovery(row.key.messageId, 1, row.payloadRevision + 1, row.s1Span.end,
                ReadAnchor(row.key.messageId, row.key.partKey, row.key.blockSlotId, row.s1Span), false,
                mapOf(row.key to row.payloadRevision + 1))
            lease = state.bridge.capturePlacementLease()
            beforeIndex = state.list.firstVisibleItemIndex
            beforeOffset = state.list.firstVisibleItemScrollOffset
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue("The newer payload is not yet placed", state.bridge.isRecoveryPending)
            scope.launch { state.scroll.input.scrollByUser(-80f) }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue("Actual movement, not only a synthetic event",
                beforeIndex != state.list.firstVisibleItemIndex || beforeOffset != state.list.firstVisibleItemScrollOffset)
            assertFalse(state.scroll.follow.isFollowing)
            println("K2_INTENT|before=$lease|after=${state.bridge.capturePlacementLease()}|pending=${state.bridge.isRecoveryPending}|from=$beforeIndex/$beforeOffset|to=${state.list.firstVisibleItemIndex}/${state.list.firstVisibleItemScrollOffset}")
            assertFalse("A real new user reading intent cancels the pending recovery", state.bridge.isRecoveryPending)
            assertNotEquals("Late old callbacks cannot inherit the new reading intent", lease, state.bridge.capturePlacementLease())
        }
    }
}
