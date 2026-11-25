package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.FlowExecution
import com.mine.mio.core.model.FlowExecutionStatus
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.feature.chat.A2uiActionBus
import com.mine.mio.feature.chat.message.FollowState
import com.mine.mio.feature.chat.message.ListAnchor
import com.mine.mio.feature.chat.message.ListTouchFlag
import com.mine.mio.feature.chat.message.LocalListAnchor
import com.mine.mio.feature.chat.message.MessageScrollController
import com.mine.mio.feature.chat.message.ReadingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestoredReadingEntryLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun restoredExpandedFlowDoesNotOverrideANewerExplicitReturn() {
        val run = FlowExecution(
            "flow", "session", "reply", FlowGraph(), "input", 0,
            status = FlowExecutionStatus.FAILED, error = "RESTORED_FLOW_DETAIL",
        )
        assertRestoredEntry("RESTORED_FLOW_DETAIL") { FlowProcessRow(run) }
    }

    @Test fun restoredExpandedA2uiFallbackDoesNotOverrideANewerExplicitReturn() {
        val raw = "<a2ui-json>RESTORED_A2UI_SOURCE</a2ui-json>"
        assertRestoredEntry(raw) {
            val context = LocalContext.current
            val host = remember { A2uiCardHost(context, A2uiActionBus()) }
            DisposableEffect(host) { onDispose { host.dispose() } }
            A2uiCard(ChatMessagePart.A2ui(raw), partIndex = 0, ordinal = 0, host = host, hazeState = null)
        }
    }

    private fun assertRestoredEntry(detail: String, content: @Composable () -> Unit) {
        var mounted by mutableStateOf(true)
        var readingStarts = 0
        lateinit var scroll: MessageScrollController
        lateinit var reading: ReadingState
        compose.setContent {
            val list = rememberLazyListState()
            val follow = remember { FollowState(24f, 12f) }
            val controller = remember { MessageScrollController(list, follow, ListTouchFlag()) }
            val state = remember { ReadingState() }
            val anchor = remember {
                ListAnchor(onReadingStart = { token, detach ->
                    state.add(token)
                    if (detach) { readingStarts++; controller.read() }
                }, onReadingEnd = state::remove, onIsReading = { state.isReading })
            }
            SideEffect { scroll = controller; reading = state }
            val holder = rememberSaveableStateHolder()
            MaterialTheme {
                CompositionLocalProvider(LocalListAnchor provides anchor) {
                    if (mounted) holder.SaveableStateProvider("reading-row", content)
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(detail).assertDoesNotExist()
        assertTrue(scroll.follow.isFollowing)

        clickHeader()
        compose.onNodeWithText(detail).assertExists()
        assertEquals(1, readingStarts)
        assertTrue(reading.isReading)
        assertFalse("An actual expand click starts reading", scroll.follow.isFollowing)

        compose.runOnIdle { mounted = false }
        compose.waitForIdle()
        compose.onNodeWithText(detail).assertDoesNotExist()
        assertFalse("Unmount must release the old token", reading.isReading)
        compose.runOnIdle {
            scroll.requestBottom()
            mounted = true
        }
        compose.waitForIdle()
        compose.onNodeWithText(detail).assertExists()
        assertEquals("Saveable expansion restoration is not a new click", 1, readingStarts)
        assertTrue("The newer FAB/send intent must survive remount", scroll.follow.isFollowing)
        assertTrue("Remount must not cancel the outstanding return request", scroll.requestedBottom)

        clickHeader()
        clickHeader()
        assertEquals("A later real reopen is a fresh reading action", 2, readingStarts)
        assertFalse(scroll.follow.isFollowing)
    }

    private fun clickHeader() {
        compose.onNode(hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }
}
