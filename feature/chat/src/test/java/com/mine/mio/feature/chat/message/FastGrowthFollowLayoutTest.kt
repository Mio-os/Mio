package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FastGrowthFollowLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun sampleMessages(count: Int) = (0 until count).map { i ->
        ChatMessage("m$i", if (i % 2 == 0) ChatRole.User else ChatRole.Assistant, listOf(ChatMessagePart.Text("row $i")))
    }

    @Test
    fun largeGrowthDuringProgrammaticScrollKeepsFollowingAndPinsAfterRelease() {
        val messages = sampleMessages(4)
        val rows = messages.indices.map { MessageReadRow(it) }
        var tailHeightDp by mutableIntStateOf(200)
        lateinit var listState: LazyListState
        lateinit var followState: FollowState
        lateinit var scope: CoroutineScope

        compose.setContent {
            MioTheme {
                val density = LocalDensity.current
                listState = rememberLazyListState(initialFirstVisibleItemIndex = 3)
                followState = remember { FollowState(with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() }) }
                val touchFlag = remember { ListTouchFlag() }
                val scroll = remember { MessageScrollController(listState, followState, touchFlag) }
                scope = rememberCoroutineScope()
                MessageListScrollEffects(
                    scroll = scroll, sid = "s1",
                    savedScroll = null, probeSlot = 0, bottomPaddingPx = 0f,
                    sentMessageId = null, hasNewer = false, messages = messages, rows = rows,
                )
                LazyColumn(Modifier.width(360.dp).height(500.dp).trackListTouch(touchFlag).nestedScroll(scroll.userScrollConnection), state = listState, overscrollEffect = null) {
                    items(messages.size, key = { messages[it].id }) { index ->
                        val h = if (index == messages.lastIndex) tailHeightDp else 180
                        Box(Modifier.fillMaxWidth().height(h.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(followState.isFollowing)

        val gate = CompletableDeferred<Unit>()
        scope.launch { listState.scroll { gate.await() } }
        compose.waitUntil(3_000) { listState.isScrollInProgress }

        try {
            compose.runOnIdle { tailHeightDp = 700 }
            compose.waitForIdle()
            compose.runOnIdle {
                val layout = listState.layoutInfo
                val tail = layout.visibleItemsInfo.last()
                val overhang = layout.lastItemOverhangPx(0f)
                assertTrue("The grown tail must have been measured", tail.size > layout.viewportSize.height)
                assertTrue("The held scroll must expose a finite large overhang",
                    overhang != null && overhang.isFinite() && overhang > layout.viewportSize.height / 2f)
                assertTrue("The programmatic scroll must still own the mutation", listState.isScrollInProgress)
                assertTrue("Programmatic scroll + >24dp growth must not falsely detach", followState.isFollowing)
            }
        } finally {
            gate.complete(Unit)
        }
        compose.waitUntil(3_000) {
            !listState.isScrollInProgress && (listState.layoutInfo.lastItemOverhangPx(0f) ?: 999f) <= 2f
        }
        assertTrue(followState.isFollowing)
    }

    @Test
    fun rapidGrowthPushingLastRowOffscreenStillFollowsToTail() {
        val messages = sampleMessages(4)
        val rows = messages.indices.map { MessageReadRow(it) }
        var middleHeightDp by mutableIntStateOf(160)
        lateinit var listState: LazyListState
        lateinit var followState: FollowState
        lateinit var scope: CoroutineScope

        compose.setContent {
            MioTheme {
                val density = LocalDensity.current
                listState = rememberLazyListState(initialFirstVisibleItemIndex = 3)
                followState = remember { FollowState(with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() }) }
                val touchFlag = remember { ListTouchFlag() }
                val scroll = remember { MessageScrollController(listState, followState, touchFlag) }
                scope = rememberCoroutineScope()
                MessageListScrollEffects(
                    scroll = scroll, sid = "s2",
                    savedScroll = null, probeSlot = 0, bottomPaddingPx = 0f,
                    sentMessageId = null, hasNewer = false, messages = messages, rows = rows,
                )
                LazyColumn(Modifier.width(360.dp).height(500.dp).trackListTouch(touchFlag).nestedScroll(scroll.userScrollConnection), state = listState, overscrollEffect = null) {
                    items(messages.size, key = { messages[it].id }) { index ->
                        val h = if (index == 2) middleHeightDp else 160
                        Box(Modifier.fillMaxWidth().height(h.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(followState.isFollowing)

        val gate = CompletableDeferred<Unit>()
        scope.launch { listState.scroll { gate.await() } }
        compose.waitUntil(3_000) { listState.isScrollInProgress }
        try {
            compose.runOnIdle { middleHeightDp = 1200 }
            compose.waitForIdle()
            compose.runOnIdle {
                val layout = listState.layoutInfo
                assertTrue("The grown middle row must have been measured",
                    layout.visibleItemsInfo.first { it.index == 2 }.size > layout.viewportSize.height)
                assertTrue("Growth must push the true last row outside the viewport",
                    layout.lastItemOverhangPx(0f) == Float.POSITIVE_INFINITY)
                assertTrue("The programmatic scroll must still own the mutation", listState.isScrollInProgress)
                assertTrue("An offscreen tail during programmatic scroll must retain Following", followState.isFollowing)
            }
        } finally {
            gate.complete(Unit)
        }
        compose.waitUntil(3_000) {
            val ov = listState.layoutInfo.lastItemOverhangPx(0f)
            !listState.isScrollInProgress && ov != null && ov.isFinite() && ov <= 2f
        }
        assertTrue("Pushing last row offscreen during streaming must chase tail, not detach", followState.isFollowing)
    }

    @Test
    fun userScrollUpDuringFollowingStillDetaches() {
        val messages = sampleMessages(8)
        val rows = messages.indices.map { MessageReadRow(it) }
        lateinit var listState: LazyListState
        lateinit var followState: FollowState

        compose.setContent {
            MioTheme {
                val density = LocalDensity.current
                listState = rememberLazyListState(initialFirstVisibleItemIndex = 7)
                followState = remember { FollowState(with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() }) }
                val touchFlag = remember { ListTouchFlag() }
                val scroll = remember { MessageScrollController(listState, followState, touchFlag) }
                MessageListScrollEffects(
                    scroll = scroll, sid = "s3",
                    savedScroll = null, probeSlot = 0, bottomPaddingPx = 0f,
                    sentMessageId = null, hasNewer = false, messages = messages, rows = rows,
                )
                LazyColumn(Modifier.width(360.dp).height(400.dp).testTag("list")
                    .trackListTouch(touchFlag).nestedScroll(scroll.userScrollConnection), state = listState, overscrollEffect = null) {
                    items(messages.size, key = { messages[it].id }) {
                        Box(Modifier.fillMaxWidth().height(160.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(followState.isFollowing)

        compose.onNodeWithTag("list").performTouchInput { swipeDown() }
        compose.waitForIdle()
        assertFalse("User dragging up while following must still detach", followState.isFollowing)
    }

    @Test
    fun highSpeedGrowthWithBurstPushingFooterOffscreenNeverTeleports() {
        val messages = sampleMessages(4)
        val rows = messages.indices.map { MessageReadRow(it) }
        var bodyHeightDp by mutableIntStateOf(160)
        lateinit var listState: LazyListState
        lateinit var followState: FollowState
        var bottomPaddingPx = 0f

        compose.setContent {
            MioTheme {
                val density = LocalDensity.current
                val bottomPadDp = 165.dp
                bottomPaddingPx = with(density) { bottomPadDp.toPx() }
                listState = rememberLazyListState(initialFirstVisibleItemIndex = 3)
                followState = remember { FollowState(with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() }) }
                val touchFlag = remember { ListTouchFlag() }
                val scroll = remember { MessageScrollController(listState, followState, touchFlag) }
                MessageListScrollEffects(
                    scroll = scroll, sid = "s4",
                    savedScroll = null, probeSlot = 0, bottomPaddingPx = bottomPaddingPx,
                    sentMessageId = null, hasNewer = false, messages = messages, rows = rows,
                )
                LazyColumn(
                    modifier = Modifier.width(360.dp).height(500.dp)
                        .trackListTouch(touchFlag).nestedScroll(scroll.userScrollConnection),
                    state = listState,
                    contentPadding = PaddingValues(bottom = bottomPadDp),
                    overscrollEffect = null,
                ) {
                    items(messages.size, key = { messages[it].id }) { index ->
                        val h = when (index) {
                            2 -> bodyHeightDp
                            3 -> 16
                            else -> 180
                        }
                        Box(Modifier.fillMaxWidth().height(h.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(followState.isFollowing)

        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { bodyHeightDp = 520 }
            repeat(60) {
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
            }
            compose.runOnUiThread {
                assertTrue("Precondition: body item 2 should now be the anchor", listState.firstVisibleItemIndex == 2)
                assertTrue("Precondition: settled at tail", (listState.layoutInfo.lastItemOverhangPx(bottomPaddingPx) ?: 999f) <= 2f)
            }

            var sawOffscreenFooter = false
            var maxSingleFrameJumpPx = 0
            var prevOffset = compose.runOnUiThread { listState.firstVisibleItemScrollOffset }

            compose.runOnUiThread { bodyHeightDp += 260 }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.runOnUiThread {
                if (listState.layoutInfo.lastItemOverhangPx(bottomPaddingPx) == Float.POSITIVE_INFINITY) {
                    sawOffscreenFooter = true
                }
                val cur = listState.firstVisibleItemScrollOffset
                val jump = kotlin.math.abs(cur - prevOffset)
                if (jump > maxSingleFrameJumpPx) maxSingleFrameJumpPx = jump
                prevOffset = cur
            }

            repeat(90) { frame ->
                if (frame in 2..10 && frame % 2 == 0) {
                    compose.runOnUiThread { bodyHeightDp += 45 }
                }
                compose.mainClock.advanceTimeByFrame()
                compose.waitForIdle()
                compose.runOnUiThread {
                    if (listState.layoutInfo.lastItemOverhangPx(bottomPaddingPx) == Float.POSITIVE_INFINITY) {
                        sawOffscreenFooter = true
                    }
                    val cur = listState.firstVisibleItemScrollOffset
                    val jump = kotlin.math.abs(cur - prevOffset)
                    if (jump > maxSingleFrameJumpPx) maxSingleFrameJumpPx = jump
                    prevOffset = cur
                }
            }

            compose.runOnUiThread {
                val finalOv = listState.layoutInfo.lastItemOverhangPx(bottomPaddingPx)
                assertTrue("Burst must actually push #ftr offscreen so lastItemOverhangPx reports +Infinity", sawOffscreenFooter)
                assertTrue(
                    "Near-tail offscreen growth must chase smoothly via spring instead of snapToTail teleport: maxSingleFrameJumpPx=$maxSingleFrameJumpPx",
                    maxSingleFrameJumpPx < 90,
                )
                assertTrue("Must remain Following after smooth chase", followState.isFollowing)
                assertTrue("Must settle smoothly at bottom anchor: finalOv=$finalOv", finalOv != null && finalOv.isFinite() && finalOv <= 2f)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
