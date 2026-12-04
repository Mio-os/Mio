package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 端到端真实 LazyColumn 布局回归：覆盖多屏历史下的 2×2 滚动行为矩阵，
 * 以及「思考展开再收起不塌底」「发送后键盘收起贴齐首屏顶线」两个关键真机场景。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class PinUserMessageLayoutTest {
    @get:Rule val compose = createComposeRule()

    private class Harness(
        initialMessages: List<ChatMessage>,
        initialHeights: Map<String, Dp>,
        autoScroll: Boolean,
        pinUserMessage: Boolean,
        initialBottomDp: Dp,
    ) {
        var messages by mutableStateOf(initialMessages)
        var heights by mutableStateOf(initialHeights)
        var sentMessageId by mutableStateOf<String?>(null)
        var autoScroll by mutableStateOf(autoScroll)
        var pinUserMessage by mutableStateOf(pinUserMessage)
        var baseBottomDp by mutableStateOf(initialBottomDp)
        lateinit var list: LazyListState
        lateinit var scroll: MessageScrollController
        var baseBottomPx by mutableIntStateOf(0)
    }

    private fun mount(
        autoScroll: Boolean,
        pinUserMessage: Boolean,
        historyCount: Int = 12,
        initialBottomDp: Dp = 64.dp,
    ): Harness {
        val initial = (0 until historyCount).map { i ->
            ChatMessage(
                id = "h$i",
                role = if (i % 2 == 0) ChatRole.User else ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("历史 $i")),
            )
        }
        val heights = initial.associate { it.id to 80.dp }
        val h = Harness(initial, heights, autoScroll, pinUserMessage, initialBottomDp)
        compose.setContent {
            val density = LocalDensity.current
            h.baseBottomPx = with(density) { h.baseBottomDp.roundToPx() }
            val peekMaxPx = with(density) { TopStageMaxPeekDp.roundToPx() }
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = initial.lastIndex)
            val follow = remember {
                FollowState(
                    detachBandPx = with(density) { FollowBandDp.toPx() },
                    attachBandPx = with(density) { AttachBandDp.toPx() },
                )
            }
            val touch = remember { ListTouchFlag() }
            val scroll = remember(listState, follow) { MessageScrollController(listState, follow, touch) }
            val positions = remember { BodyReadPositions() }
            h.list = listState
            h.scroll = scroll
            val messages = h.messages
            val rows = remember(messages) { messages.indices.map { MessageReadRow(it) } }
            CompositionLocalProvider(
                LocalNavForeground provides true,
                LocalTopStageAnchor provides scroll.topStage,
            ) {
                MessageListScrollEffects(
                    scroll = scroll,
                    sid = "s1",
                    savedScroll = null,
                    probeSlot = 0,
                    bottomPaddingPx = with(density) { h.baseBottomDp.toPx() },
                    sentMessageId = h.sentMessageId,
                    hasNewer = false,
                    positions = positions,
                    messages = messages,
                    rows = rows,
                    autoScroll = h.autoScroll,
                    pinUserMessage = h.pinUserMessage,
                    peekMaxPx = peekMaxPx,
                )
                LazyColumn(
                    state = listState,
                    modifier = Modifier.width(360.dp).height(600.dp),
                    // 模拟真实聊天页：顶部含状态栏 + 悬浮顶栏 + spacingL，底部固定基础留白
                    contentPadding = PaddingValues(top = 96.dp, bottom = h.baseBottomDp),
                ) {
                    itemsIndexed(rows, key = { _, row -> row.key(messages) }) { rowIndex, row ->
                        val msg = messages[row.index]
                        val isLast = rowIndex == rows.lastIndex
                        val spacing = if (isLast) Modifier else Modifier.padding(bottom = 12.dp)
                        val rowModifier = if (isLast && h.pinUserMessage) {
                            spacing.topStageMinHeight(scroll.topStage, msg.id)
                        } else {
                            spacing
                        }
                        Column(rowModifier) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(h.heights[msg.id] ?: 60.dp)
                                    .topStageAnchorMeasure(scroll.topStage, msg.id),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        return h
    }

    @Test
    fun `autoScroll=true pinUserMessage=true pins flush to top then hands off seamlessly to follow`() {
        val h = mount(autoScroll = true, pinUserMessage = true)
        val userIndex = h.messages.size
        compose.runOnUiThread {
            h.heights = h.heights + ("u_new" to 60.dp) + ("a_new" to 40.dp)
            h.messages = h.messages +
                ChatMessage("u_new", ChatRole.User, listOf(ChatMessagePart.Text("新问题"))) +
                ChatMessage("a_new", ChatRole.Assistant, emptyList())
            h.sentMessageId = "u_new"
        }
        compose.waitForIdle()

        // 1. 用户消息精确停在首屏同一顶线（offset == 0）
        assertEquals("用户消息必须置顶到首可见项", userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
        val minHeightInitial = h.scroll.topStage.lastRowMinHeightPx
        assertTrue("回复尚未满屏时末行应保持最小舞台高度", minHeightInitial > 0)
        assertTrue(h.scroll.topStage.pinned)

        // 2. 回复在下方生长但仍未满一屏：用户消息纹丝不动，minHeight 恒定零重算
        compose.runOnUiThread { h.heights = h.heights + ("a_new" to 220.dp) }
        compose.waitForIdle()
        assertEquals(userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
        assertEquals("未满屏生长时 minHeight 不应抖动", minHeightInitial, h.scroll.topStage.lastRowMinHeightPx)

        // 3. 回复长破一整屏：自然溢出并无缝交棒给自动跟随，真实末项贴紧底锚线，且保留 minHeight
        compose.runOnUiThread { h.heights = h.heights + ("a_new" to 900.dp) }
        compose.waitForIdle()
        assertFalse(h.scroll.topStage.pinned)
        assertEquals("溢出后仍应保留 minHeight 防收起塌底", minHeightInitial, h.scroll.topStage.lastRowMinHeightPx)
        assertTrue("满屏后应自动跟随到新尾部", h.scroll.follow.isFollowing)
        val overhang = h.list.layoutInfo.lastItemOverhangPx(h.baseBottomPx.toFloat()) ?: Float.POSITIVE_INFINITY
        assertTrue("满屏交棒后末项底边应贴紧锚线，实际 overhang=$overhang", overhang <= 4f)
    }

    @Test
    fun `expanding thinking past one screen and collapsing back stays pinned at top without collapsing to bottom`() {
        val h = mount(autoScroll = true, pinUserMessage = true)
        val userIndex = h.messages.size
        compose.runOnUiThread {
            h.heights = h.heights + ("u_new" to 60.dp) + ("a_new" to 120.dp)
            h.messages = h.messages +
                ChatMessage("u_new", ChatRole.User, listOf(ChatMessagePart.Text("解释一下"))) +
                ChatMessage("a_new", ChatRole.Assistant, listOf(ChatMessagePart.Text("简短回答")))
            h.sentMessageId = "u_new"
        }
        compose.waitForIdle()
        assertEquals(userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)

        // 模拟展开思考：末项瞬间拉高至超过一整屏
        compose.runOnUiThread { h.heights = h.heights + ("a_new" to 950.dp) }
        compose.waitForIdle()
        assertTrue("思考展开后末行真实高度应超过一屏", h.scroll.topStage.lastRowMinHeightPx > 0)

        // 模拟收起思考：末项恢复为 120.dp 短回答 → 因 minHeight 仍在，绝不塌到底部，用户消息回归精确顶线
        compose.runOnUiThread { h.heights = h.heights + ("a_new" to 120.dp) }
        compose.waitForIdle()
        assertEquals("思考收起后用户消息必须保持置顶，不能塌回底部", userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
    }

    @Test
    fun `keyboard closing after send expands minHeight and recenters pinned message flush to top`() {
        // 模拟发送瞬间键盘处于弹出态（bottom = 260.dp）
        val h = mount(autoScroll = true, pinUserMessage = true, initialBottomDp = 260.dp)
        val userIndex = h.messages.size
        compose.runOnUiThread {
            h.heights = h.heights + ("u_new" to 60.dp) + ("a_new" to 80.dp)
            h.messages = h.messages +
                ChatMessage("u_new", ChatRole.User, listOf(ChatMessagePart.Text("键盘开着发送"))) +
                ChatMessage("a_new", ChatRole.Assistant, emptyList())
            h.sentMessageId = "u_new"
        }
        compose.waitForIdle()
        assertEquals(userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
        val minHeightWithIme = h.scroll.topStage.lastRowMinHeightPx

        // 发送后键盘逐帧收起（260.dp → 64.dp）：验证每一帧布局期同帧抵消，零偏移、零回弹
        compose.mainClock.autoAdvance = false
        try {
            val steps = listOf(240.dp, 210.dp, 180.dp, 150.dp, 120.dp, 90.dp, 64.dp)
            for (bottom in steps) {
                compose.runOnUiThread { h.baseBottomDp = bottom }
                compose.mainClock.advanceTimeByFrame()
                val anchorOffset = h.list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == userIndex }?.offset
                assertEquals(
                    "键盘收起中途 bottom=$bottom 应同帧零位移（无 1 帧相位差回弹）",
                    0,
                    anchorOffset,
                )
                assertEquals(userIndex, h.list.firstVisibleItemIndex)
                assertEquals(0, h.list.firstVisibleItemScrollOffset)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()

        assertTrue(
            "键盘收起后 minHeight 应随净可视区同步扩大",
            h.scroll.topStage.lastRowMinHeightPx > minHeightWithIme,
        )
        assertEquals("键盘收起后用户消息必须贴齐首屏顶线，不能出现额外空隙", userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
    }

    @Test
    fun `keyboard opening while short reply is pinned shrinks minHeight without scrolling into blank space`() {
        val h = mount(autoScroll = true, pinUserMessage = true, initialBottomDp = 64.dp)
        val userIndex = h.messages.size
        compose.runOnUiThread {
            h.heights = h.heights + ("u_new" to 60.dp) + ("a_new" to 80.dp)
            h.messages = h.messages +
                ChatMessage("u_new", ChatRole.User, listOf(ChatMessagePart.Text("短问题"))) +
                ChatMessage("a_new", ChatRole.Assistant, listOf(ChatMessagePart.Text("短回答")))
            h.sentMessageId = "u_new"
        }
        compose.waitForIdle()
        assertEquals(userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
        val minHeightClosed = h.scroll.topStage.lastRowMinHeightPx

        // 键盘弹出（bottom 从 64.dp 涨到 260.dp），短回复仍完全在键盘之上 ⇒ 不得误判溢出或乱滚
        compose.runOnUiThread { h.baseBottomDp = 260.dp }
        compose.waitForIdle()

        assertTrue(h.scroll.topStage.lastRowMinHeightPx < minHeightClosed)
        assertTrue("短回复未超键盘时应保持 pinned", h.scroll.topStage.pinned)
        assertEquals(userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
    }

    @Test
    fun `autoScroll=false pinUserMessage=true pins sent message and stops following once reply overflows`() {
        val h = mount(autoScroll = false, pinUserMessage = true)
        val userIndex = h.messages.size
        compose.runOnUiThread {
            h.heights = h.heights + ("u_new" to 60.dp) + ("a_new" to 40.dp)
            h.messages = h.messages +
                ChatMessage("u_new", ChatRole.User, listOf(ChatMessagePart.Text("新问题"))) +
                ChatMessage("a_new", ChatRole.Assistant, emptyList())
            h.sentMessageId = "u_new"
        }
        compose.waitForIdle()

        assertEquals(userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
        assertFalse(h.scroll.follow.isFollowing)

        // 回复长破一整屏后，关闭自动跟随 ⇒ 停在原处不往下追
        compose.runOnUiThread { h.heights = h.heights + ("a_new" to 900.dp) }
        compose.waitForIdle()
        assertFalse(h.scroll.topStage.pinned)
        assertEquals("关闭自动跟随时满屏后应继续停在用户消息顶边", userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
    }

    @Test
    fun `autoScroll=true pinUserMessage=false jumps to bottom and follows reply`() {
        val h = mount(autoScroll = true, pinUserMessage = false)
        compose.runOnUiThread {
            h.heights = h.heights + ("u_new" to 60.dp) + ("a_new" to 800.dp)
            h.messages = h.messages +
                ChatMessage("u_new", ChatRole.User, listOf(ChatMessagePart.Text("新问题"))) +
                ChatMessage("a_new", ChatRole.Assistant, emptyList())
            h.sentMessageId = "u_new"
        }
        compose.waitForIdle()
        assertEquals(0, h.scroll.topStage.lastRowMinHeightPx)
        assertTrue(h.scroll.follow.isFollowing)
        val overhang = h.list.layoutInfo.lastItemOverhangPx(h.baseBottomPx.toFloat()) ?: Float.POSITIVE_INFINITY
        assertTrue("关闭置顶+开启跟随时应直接贴底，实际 overhang=$overhang", overhang <= 4f)
    }

    @Test
    fun `regenerating while pinned keeps user message stationary on every frame without drop and pushback`() {
        val h = mount(autoScroll = true, pinUserMessage = true)
        val userIndex = h.messages.size
        val userMsg = ChatMessage("u_new", ChatRole.User, listOf(ChatMessagePart.Text("写一首诗")))
        val oldReply = ChatMessage("a_old", ChatRole.Assistant, listOf(ChatMessagePart.Text("旧回答")))
        compose.runOnUiThread {
            h.heights = h.heights + ("u_new" to 60.dp) + ("a_old" to 80.dp)
            h.messages = h.messages + userMsg + oldReply
            h.sentMessageId = "u_new"
        }
        compose.waitForIdle()
        assertEquals(userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
        assertTrue(h.scroll.topStage.pinned)

        compose.mainClock.autoAdvance = false
        try {
            // 1. 点击重试：旧回复切走，用户消息临时成为末行 → 首帧零下掉
            compose.runOnUiThread {
                h.messages = h.messages.dropLast(1)
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            assertEquals("首帧应已生效移除旧回复", userIndex + 1, h.list.layoutInfo.totalItemsCount)
            val anchorOffsetAfterRemove = h.list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == userIndex }?.offset
            assertEquals("重试切走旧回复首帧用户消息绝不能下掉", 0, anchorOffsetAfterRemove)
            assertEquals(userIndex, h.list.firstVisibleItemIndex)
            assertEquals(0, h.list.firstVisibleItemScrollOffset)

            // 2. 等待首包期间再走一帧 → 仍然纹丝不动
            compose.mainClock.advanceTimeByFrame()
            val anchorOffsetWaiting = h.list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == userIndex }?.offset
            assertEquals("等待新回复期间用户消息应稳停顶线", 0, anchorOffsetWaiting)

            // 3. 新回复入列 → 首帧同帧扣除 otherHeight，零回推、零过冲
            compose.runOnUiThread {
                h.heights = h.heights + ("a_retry" to 40.dp)
                h.messages = h.messages + ChatMessage("a_retry", ChatRole.Assistant, listOf(ChatMessagePart.Text("新")))
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            assertEquals("首帧应已生效接入新回复", userIndex + 2, h.list.layoutInfo.totalItemsCount)
            val anchorOffsetAfterNewReply = h.list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == userIndex }?.offset
            assertEquals("新回复入列首帧用户消息绝不能位移或回推", 0, anchorOffsetAfterNewReply)
            assertEquals(userIndex, h.list.firstVisibleItemIndex)
            assertEquals(0, h.list.firstVisibleItemScrollOffset)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        assertEquals(userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
        assertTrue(h.scroll.topStage.pinned)
    }

    @Test
    fun `disabling pinUserMessage removes top stage on the very first frame without top flash`() {
        val h = mount(autoScroll = true, pinUserMessage = true)
        val userIndex = h.messages.size
        compose.runOnUiThread {
            h.heights = h.heights + ("u_new" to 60.dp) + ("a_new" to 40.dp)
            h.messages = h.messages +
                ChatMessage("u_new", ChatRole.User, listOf(ChatMessagePart.Text("你"))) +
                ChatMessage("a_new", ChatRole.Assistant, listOf(ChatMessagePart.Text("你好")))
            h.sentMessageId = "u_new"
        }
        compose.waitForIdle()
        assertEquals(userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
        val pinnedStageMinHeight = h.scroll.topStage.lastRowMinHeightPx
        assertTrue(pinnedStageMinHeight > 200)

        compose.mainClock.autoAdvance = false
        try {
            // 模拟从设置页关闭「用户消息置顶」后回到聊天页的首帧：无需等 SideEffect 补清，首帧即撤除舞台高度并贴底
            compose.runOnUiThread {
                h.pinUserMessage = false
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            val lastItem = h.list.layoutInfo.visibleItemsInfo.lastOrNull()
            assertTrue(
                "关闭置顶首帧末行应恢复自然高度而非继续被舞台撑高，实际 size=${lastItem?.size}, stage=$pinnedStageMinHeight",
                lastItem != null && lastItem.size < pinnedStageMinHeight / 2,
            )
            assertTrue(
                "关闭置顶首帧应直接贴底呈现历史上下文，不能先在顶部闪一帧（firstIndex=${h.list.firstVisibleItemIndex}, userIndex=$userIndex）",
                h.list.firstVisibleItemIndex < userIndex,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
        assertFalse(h.scroll.topStage.isActive)
        assertTrue(h.list.layoutInfo.isAtBottom(h.baseBottomPx.toFloat()))
    }
}
