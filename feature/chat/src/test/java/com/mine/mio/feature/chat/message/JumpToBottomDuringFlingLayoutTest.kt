package com.mine.mio.feature.chat.message

import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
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

    @Test
    fun coldStartPrependFlingAndJumpToBottomDoesNotDeadlockOrFlashBack() {
        val initialMessages = sampleMessages(100, 150)
        val fullMessages = sampleMessages(0, 150)
        var messages by mutableStateOf(initialMessages)
        lateinit var listState: LazyListState
        lateinit var scroll: MessageScrollController
        lateinit var pageWindow: PageRowWindow

        compose.setContent {
            MioTheme {
                val list = rememberLazyListState(initialMessages.lastIndex, TailScrollOffset)
                val follow = remember { FollowState(24f, 12f) }
                val touch = remember { ListTouchFlag() }
                val controller = remember { MessageScrollController(list, follow, touch) }
                val uiScope = rememberCoroutineScope()
                val current = messages
                val wanted = remember(current) { current.indices.map { MessageReadRow(it) } }
                val window = rememberPageRowWindow(
                    wanted = wanted,
                    messages = current,
                    state = list,
                    newerCount = 0,
                    fastForward = controller.requestedBottom,
                )
                val positions = remember { BodyReadPositions() }
                val paging = rememberPageScroll(
                    state = list, rows = window.rows, hasOlder = false, hasNewer = false,
                    onLoadPage = {}, onWarmPages = {}, touch = touch, input = controller.input,
                    body = remember { BodyPagingEdges(positions) }, pagePending = window.pending,
                )
                SideEffect {
                    listState = list
                    scroll = controller
                    pageWindow = window
                }
                MessageListScrollEffects(
                    scroll = controller, sid = "cold-start-fling", savedScroll = null, probeSlot = 0,
                    bottomPaddingPx = 48f, sentMessageId = null, hasNewer = false,
                    rowsPending = window.pending, positions = positions, messages = current, rows = window.rows,
                )
                Box(Modifier.width(393.dp).height(800.dp)) {
                    LazyColumn(
                        state = list,
                        userScrollEnabled = false,
                        overscrollEffect = null,
                        contentPadding = PaddingValues(bottom = 48.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("list")
                            .nestedScroll(paging)
                            .then(rememberMessageScrollInputModifier(controller.input)),
                    ) {
                        items(window.rows.size, key = { window.rows[it].key(current) }) { index ->
                            Box(Modifier.fillMaxWidth().height(100.dp))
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
        assertTrue("Cold start should begin at bottom", listState.layoutInfo.isAtBottom(48f))

        compose.mainClock.autoAdvance = false
        try {
            // 冷启动第二阶段前插 100 行旧历史，触发 32 行分批发布
            compose.runOnUiThread { messages = fullMessages }
            stepFrame()
            assertTrue("Prepending 100 older rows must enter staged publication", pageWindow.pending)

            // 连续 3 轮：快速上滑产生惯性 -> 惯性中瞬间点回到底部
            repeat(3) { round ->
                compose.onNodeWithTag("list").performTouchInput {
                    swipe(start = Offset(width / 2f, height * 0.2f), end = Offset(width / 2f, height * 0.85f), durationMillis = 100L)
                }
                repeat(2) { stepFrame() }
                assertFalse("Round $round: must have scrolled away from bottom during fling", listState.layoutInfo.isAtBottom(48f))

                compose.onNodeWithContentDescription("回到底部").performClick()
                repeat(6) { stepFrame() }
                assertFalse("Round $round: PageRowWindow must not deadlock pending", pageWindow.pending)
                assertFalse("Round $round: requestedBottom must clear after snap", scroll.requestedBottom)
                assertTrue("Round $round: must land at bottom", listState.layoutInfo.isAtBottom(48f))
                assertTrue("Round $round: follow must be active at bottom", scroll.follow.isFollowing)
            }

            // 第 4 次回底后再往上滑并静置 2.4 秒：必须稳定停在上方，绝不能延时回闪到底部
            compose.onNodeWithTag("list").performTouchInput {
                swipe(start = Offset(width / 2f, height * 0.2f), end = Offset(width / 2f, height * 0.85f), durationMillis = 100L)
            }
            repeat(150) { frameIndex ->
                stepFrame()
                assertFalse("Frame $frameIndex: must stay detached while reading above", scroll.follow.isFollowing)
                assertFalse("Frame $frameIndex: must not retain requestedBottom", scroll.requestedBottom)
                assertFalse("Frame $frameIndex: must not flash back to bottom", listState.layoutInfo.isAtBottom(48f))
            }
            assertEquals(fullMessages.size, listState.layoutInfo.totalItemsCount)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun upwardFlingAndBrakeDuringPagePrependWithoutFastForwardStillCompletesStaging() {
        val initialMessages = sampleMessages(100, 150)
        val fullMessages = sampleMessages(0, 150)
        var messages by mutableStateOf(initialMessages)
        lateinit var listState: LazyListState
        lateinit var scroll: MessageScrollController
        lateinit var scope: CoroutineScope
        lateinit var pageWindow: PageRowWindow

        compose.setContent {
            MioTheme {
                val list = rememberLazyListState(initialMessages.lastIndex, TailScrollOffset)
                val follow = remember { FollowState(24f, 12f) }
                val touch = remember { ListTouchFlag() }
                val controller = remember { MessageScrollController(list, follow, touch) }
                val uiScope = rememberCoroutineScope()
                val current = messages
                val wanted = remember(current) { current.indices.map { MessageReadRow(it) } }
                val window = rememberPageRowWindow(wanted, current, list, newerCount = 0, fastForward = false)
                SideEffect {
                    listState = list
                    scroll = controller
                    scope = uiScope
                    pageWindow = window
                }
                LazyColumn(
                    state = list,
                    userScrollEnabled = false,
                    overscrollEffect = null,
                    modifier = Modifier
                        .width(393.dp)
                        .height(800.dp)
                        .testTag("list")
                        .then(rememberMessageScrollInputModifier(controller.input)),
                ) {
                    items(window.rows.size, key = { window.rows[it].key(current) }) { index ->
                        Box(Modifier.fillMaxWidth().height(100.dp))
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { messages = fullMessages }
            stepFrame()
            assertTrue("Staged prepend should be active", pageWindow.pending)

            // 惯性上滑中途突然刹停：无 fastForward 时 PageRowWindow 也绝不能死锁
            compose.onNodeWithTag("list").performTouchInput {
                swipe(start = Offset(width / 2f, height * 0.2f), end = Offset(width / 2f, height * 0.85f), durationMillis = 100L)
            }
            repeat(2) { stepFrame() }
            scope.launch { scroll.stopActiveFling() }
            repeat(24) { stepFrame() }

            assertFalse("PageRowWindow must finish all batches after fling brake", pageWindow.pending)
            assertEquals(fullMessages.size, listState.layoutInfo.totalItemsCount)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun jumpToBottomInSharedTransitionLayoutClearsScrollBackAmountAndNeverSnapsBackOnScrollUp() {
        lateinit var listState: LazyListState
        lateinit var scroll: MessageScrollController
        lateinit var scope: CoroutineScope
        var coords118: LayoutCoordinates? = null

        compose.setContent {
            MioTheme {
                SharedTransitionLayout {
                    val list = rememberLazyListState(initialFirstVisibleItemIndex = 20)
                    val cacheWindow = remember {
                        LazyLayoutCacheWindow(aheadFraction = 0.5f, behindFraction = 0.2f, isNonScrollCachingEnabled = true)
                    }
                    val follow = remember { FollowState(24f, 12f).apply { startDetached("test") } }
                    val touch = remember { ListTouchFlag() }
                    val controller = remember { MessageScrollController(list, follow, touch) }
                    val uiScope = rememberCoroutineScope()
                    val padding = remember { PaddingValues(top = 110.dp, bottom = 180.dp) }
                    val inputMod = rememberMessageScrollInputModifier(controller.input)
                    val listContent: LazyListScope.() -> Unit = remember {
                        {
                            items(120, key = { "row-$it" }) { idx ->
                                val h = when (idx) {
                                    119 -> 60.dp
                                    118 -> 900.dp
                                    117 -> 90.dp
                                    116 -> 1800.dp
                                    else -> 120.dp
                                }
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(h)
                                        .onGloballyPositioned {
                                            if (idx == 118) coords118 = it
                                        },
                                )
                            }
                        }
                    }
                    SideEffect {
                        controller.bottomPadding = 180f
                        listState = list
                        scroll = controller
                        scope = uiScope
                    }
                    MessageFollowEffect(controller, probeSlot = 0)
                    Box(Modifier.width(393.dp).height(800.dp)) {
                        LazyColumn(
                            state = list,
                            cacheWindow = cacheWindow,
                            userScrollEnabled = false,
                            overscrollEffect = null,
                            contentPadding = padding,
                            modifier = Modifier.fillMaxSize().testTag("list").then(inputMod),
                            content = listContent,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        // 1. 显式回底：必须通过二次精确坐标定锚把 layoutInfo.scrollBackAmount 归零，不能留 10^9 px 雷
        scope.launch { scroll.jumpToBottom() }
        compose.waitForIdle()
        val bottomY = checkNotNull(coords118).positionInRoot().y
        val scrollBackAmount = listState.layoutInfo.javaClass
            .getDeclaredField("scrollBackAmount").apply { isAccessible = true }.getFloat(listState.layoutInfo)
        assertEquals("snapToTail must leave zero scrollBackAmount in LookaheadScope", 0f, scrollBackAmount, 0.01f)

        // 2. 模拟真机 sibling 动画（如 FAB 隐去）触发 approach-only 重测清掉 approachLayoutInfo.remeasureNeeded
        compose.runOnUiThread {
            val appr = LazyListState::class.java.getDeclaredField("approachLayoutInfo").apply { isAccessible = true }.get(listState)
            appr?.javaClass?.getDeclaredField("remeasureNeeded")?.apply { isAccessible = true }?.setBoolean(appr, false)
            scroll.follow.startDetached("user")
        }

        // 3. 先小步上滑命中 copyWithScrollDeltaWithoutRemeasure，再跨过末项触发 forceRemeasure：
        //    绝对不能触发 _scrollDeltaBetweenPasses 回弹弹簧把 item 118 拉回底部！
        compose.mainClock.autoAdvance = false
        try {
            repeat(3) {
                compose.runOnUiThread { listState.dispatchRawDelta(-40f) }
                stepFrame()
            }
            val afterSmallY = checkNotNull(coords118).positionInRoot().y
            assertTrue("Small upward scroll should move item 118 downward: bottom=$bottomY after=$afterSmallY", afterSmallY > bottomY + 60f)

            repeat(8) { frame ->
                compose.runOnUiThread { listState.dispatchRawDelta(-150f) }
                stepFrame()
                val deltaHolder = LazyListState::class.java
                    .getDeclaredField("_lazyLayoutScrollDeltaBetweenPasses").apply { isAccessible = true }.get(listState)
                val anim = deltaHolder.javaClass
                    .getDeclaredField("_scrollDeltaBetweenPasses").apply { isAccessible = true }.get(deltaHolder)
                val delta = anim.javaClass.getMethod("getValue").invoke(anim) as Float
                assertEquals("Frame $frame: Lookahead approach delta must remain 0", 0f, delta, 0.01f)
                val attachedY = coords118?.takeIf { it.isAttached }?.positionInRoot()?.y
                if (attachedY != null) {
                    assertTrue("Frame $frame: rendered item must never snap back to bottom ($bottomY), y118=$attachedY", attachedY > bottomY + 100f)
                }
            }
            assertTrue("Should have scrolled up past item 118", listState.firstVisibleItemIndex <= 116)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun stepFrame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun sampleMessages(start: Int, endExclusive: Int): List<ChatMessage> =
        (start until endExclusive).map { index ->
            ChatMessage("m$index", ChatRole.Assistant, listOf(ChatMessagePart.Text("row $index")))
        }
}
