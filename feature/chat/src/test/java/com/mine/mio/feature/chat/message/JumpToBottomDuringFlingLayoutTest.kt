package com.mine.mio.feature.chat.message

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h800dp-mdpi")
class JumpToBottomDuringFlingLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun clickingJumpToBottomFabMidFlingPreemptsFlingAndSnapsImmediately() {
        lateinit var listState: LazyListState
        lateinit var scroll: MessageScrollController
        lateinit var scope: CoroutineScope

        compose.setContent {
            MioTheme {
                val list = rememberLazyListState(initialFirstVisibleItemIndex = 0)
                val follow = remember { FollowState(24f, 12f).apply { startDetached("test") } }
                val touch = remember { ListTouchFlag() }
                val controller = remember { MessageScrollController(list, follow, touch) }
                val uiScope = rememberCoroutineScope()
                SideEffect {
                    controller.bottomPadding = 48f
                    listState = list
                    scroll = controller
                    scope = uiScope
                }
                MessageFollowEffect(controller, probeSlot = 0)
                Box(Modifier.width(393.dp).height(800.dp)) {
                    LazyColumn(
                        state = list,
                        userScrollEnabled = false,
                        contentPadding = PaddingValues(bottom = 48.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .then(rememberMessageScrollInputModifier(controller.input)),
                    ) {
                        items(40) { idx ->
                            Box(Modifier.fillMaxWidth().height(120.dp))
                        }
                    }
                    JumpToBottomFab(
                        visible = !controller.follow.isFollowing && list.canScrollForward,
                        onClick = { uiScope.launch { controller.jumpToBottom() } },
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }
        compose.waitForIdle()
        assertFalse("Initially detached at top", listState.layoutInfo.isAtBottom(48f))

        // 模拟持续 3 秒的惯性向下滑行（UserInput fling 持有 MutatorMutex）
        compose.mainClock.autoAdvance = false
        var flingCancelled = false
        val flingJob = scope.launch {
            try {
                scroll.input.state.scroll(MutatePriority.UserInput) {
                    repeat(60) {
                        scrollBy(40f)
                        delay(50L)
                    }
                }
            } catch (e: CancellationException) {
                flingCancelled = true
                throw e
            }
        }
        compose.mainClock.advanceTimeBy(160L)
        compose.runOnIdle {
            assertTrue("Fling should be active before tapping FAB", flingJob.isActive)
            assertTrue("userScrolling should be true during active fling", scroll.userScrolling)
            assertFalse("Should still be far from bottom mid-fling", listState.layoutInfo.isAtBottom(48f))
        }

        // 在滑行中途点一下「回到底部」FAB：必须当场刹停 fling 并立即回底，不能等 3 秒惯性结束
        compose.onNodeWithContentDescription("回到底部").performClick()
        compose.mainClock.advanceTimeBy(32L)
        compose.runOnIdle {
            assertTrue("Active fling must be cancelled immediately on FAB click", flingCancelled)
            assertTrue("List must snap to bottom immediately", listState.layoutInfo.isAtBottom(48f))
            assertFalse("requestedBottom must be cleared with no lingering trigger", scroll.requestedBottom)
            assertFalse("userScrolling must return to false", scroll.userScrolling)
            assertTrue("follow must be active", scroll.follow.isFollowing)
        }
    }

    @Test
    fun jumpToBottomWhileHasNewerStopsFlingImmediatelyAndCompletesWhenLoaded() {
        lateinit var listState: LazyListState
        lateinit var scroll: MessageScrollController
        lateinit var scope: CoroutineScope

        compose.setContent {
            MioTheme {
                val list = rememberLazyListState(initialFirstVisibleItemIndex = 0)
                val follow = remember { FollowState(24f, 12f).apply { startDetached("test") } }
                val touch = remember { ListTouchFlag() }
                val controller = remember { MessageScrollController(list, follow, touch) }
                val uiScope = rememberCoroutineScope()
                SideEffect {
                    controller.bottomPadding = 48f
                    listState = list
                    scroll = controller
                    scope = uiScope
                }
                MessageFollowEffect(controller, probeSlot = 0)
                Box(Modifier.width(393.dp).height(800.dp)) {
                    LazyColumn(
                        state = list,
                        userScrollEnabled = false,
                        contentPadding = PaddingValues(bottom = 48.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .then(rememberMessageScrollInputModifier(controller.input)),
                    ) {
                        items(40) { Box(Modifier.fillMaxWidth().height(120.dp)) }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { scroll.hasNewer = true }

        compose.mainClock.autoAdvance = false
        var flingCancelled = false
        scope.launch {
            try {
                scroll.input.state.scroll(MutatePriority.UserInput) {
                    repeat(60) {
                        scrollBy(40f)
                        delay(50L)
                    }
                }
            } catch (e: CancellationException) {
                flingCancelled = true
                throw e
            }
        }
        compose.mainClock.advanceTimeBy(160L)
        scope.launch { scroll.jumpToBottom() }
        compose.mainClock.advanceTimeBy(32L)
        compose.runOnIdle {
            assertTrue("Fling must be braked even while waiting for latest page", flingCancelled)
            assertTrue("requestedBottom stays armed until latest page arrives", scroll.requestedBottom)
        }

        // 最新页到位后立即落底
        compose.runOnIdle { scroll.hasNewer = false }
        compose.mainClock.advanceTimeBy(64L)
        compose.runOnIdle {
            assertTrue("Should land at bottom once latest page arrives", listState.layoutInfo.isAtBottom(48f))
            assertFalse(scroll.requestedBottom)
        }
    }
}
