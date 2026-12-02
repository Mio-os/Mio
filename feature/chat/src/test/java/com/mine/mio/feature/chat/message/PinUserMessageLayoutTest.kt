package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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

/** 端到端真实 LazyColumn 布局回归：覆盖多屏历史下的 2×2 滚动行为矩阵（发送置顶、回复展开、满屏交棒、不跟随止步）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PinUserMessageLayoutTest {
    @get:Rule val compose = createComposeRule()

    private class Harness(
        initialMessages: List<ChatMessage>,
        initialHeights: Map<String, Dp>,
        autoScroll: Boolean,
        pinUserMessage: Boolean,
    ) {
        var messages by mutableStateOf(initialMessages)
        var heights by mutableStateOf(initialHeights)
        var sentMessageId by mutableStateOf<String?>(null)
        var autoScroll by mutableStateOf(autoScroll)
        var pinUserMessage by mutableStateOf(pinUserMessage)
        lateinit var list: LazyListState
        lateinit var scroll: MessageScrollController
        var baseBottomPx by mutableIntStateOf(0)
    }

    private fun mount(
        autoScroll: Boolean,
        pinUserMessage: Boolean,
        historyCount: Int = 12,
    ): Harness {
        val initial = (0 until historyCount).map { i ->
            ChatMessage(
                id = "h$i",
                role = if (i % 2 == 0) ChatRole.User else ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("历史 $i")),
            )
        }
        val heights = initial.associate { it.id to 80.dp }
        val h = Harness(initial, heights, autoScroll, pinUserMessage)
        compose.setContent {
            val density = LocalDensity.current
            val baseBottomDp = 64.dp
            h.baseBottomPx = with(density) { baseBottomDp.roundToPx() }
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
            val rows = remember(h.messages) { h.messages.indices.map { MessageReadRow(it) } }
            val stageSlackDp = with(density) { scroll.topStage.slackPx.toDp() }
            CompositionLocalProvider(LocalNavForeground provides true) {
                MessageListScrollEffects(
                    scroll = scroll,
                    sid = "s1",
                    savedScroll = null,
                    probeSlot = 0,
                    bottomPaddingPx = with(density) { baseBottomDp.toPx() },
                    sentMessageId = h.sentMessageId,
                    hasNewer = false,
                    positions = positions,
                    messages = h.messages,
                    rows = rows,
                    autoScroll = h.autoScroll,
                    pinUserMessage = h.pinUserMessage,
                    peekMaxPx = peekMaxPx,
                )
                LazyColumn(
                    state = listState,
                    modifier = Modifier.width(360.dp).height(600.dp),
                    contentPadding = PaddingValues(top = 12.dp, bottom = baseBottomDp + stageSlackDp),
                ) {
                    itemsIndexed(rows, key = { _, row -> row.key(h.messages) }) { _, row ->
                        val msg = h.messages[row.index]
                        Box(Modifier.fillMaxWidth().height(h.heights[msg.id] ?: 60.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        return h
    }

    @Test
    fun `autoScroll=true pinUserMessage=true pins sent message to top then hands off seamlessly to follow`() {
        val h = mount(autoScroll = true, pinUserMessage = true)
        val userIndex = h.messages.size
        // 发送用户消息 + 在飞助手空气泡
        compose.runOnUiThread {
            h.heights = h.heights + ("u_new" to 60.dp) + ("a_new" to 40.dp)
            h.messages = h.messages +
                ChatMessage("u_new", ChatRole.User, listOf(ChatMessagePart.Text("新问题"))) +
                ChatMessage("a_new", ChatRole.Assistant, emptyList())
            h.sentMessageId = "u_new"
        }
        compose.waitForIdle()

        // 1. 用户消息必须真正顶到视口顶部（不能沉在输入栏下面）
        assertEquals("用户消息必须置顶到首可见项", userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
        assertTrue("回复尚未满屏时应维持舞台留白", h.scroll.topStage.slackPx > 0f)
        assertTrue(h.scroll.topStage.holdingAnchor)

        // 2. 回复在下方生长但仍未满一屏：用户消息纹丝不动，舞台余量同步收缩
        val slackBefore = h.scroll.topStage.slackPx
        compose.runOnUiThread { h.heights = h.heights + ("a_new" to 220.dp) }
        compose.waitForIdle()
        assertEquals(userIndex, h.list.firstVisibleItemIndex)
        assertEquals(0, h.list.firstVisibleItemScrollOffset)
        assertTrue("回复生长时余量应收缩", h.scroll.topStage.slackPx < slackBefore)

        // 3. 回复长破一整屏：余量归零并无缝交棒给自动跟随，真实末项贴紧底锚线
        compose.runOnUiThread { h.heights = h.heights + ("a_new" to 900.dp) }
        compose.waitForIdle()
        assertEquals(0f, h.scroll.topStage.slackPx, 0.5f)
        assertFalse(h.scroll.topStage.holdingAnchor)
        assertTrue("满屏后应自动跟随到新尾部", h.scroll.follow.isFollowing)
        val overhang = h.list.layoutInfo.lastItemOverhangPx(h.baseBottomPx.toFloat()) ?: Float.POSITIVE_INFINITY
        assertTrue("满屏交棒后末项底边应贴紧锚线，实际 overhang=$overhang", overhang <= 4f)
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
        assertEquals(0f, h.scroll.topStage.slackPx, 0.5f)
        assertFalse(h.scroll.topStage.holdingAnchor)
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
        assertEquals(0f, h.scroll.topStage.slackPx, 0.5f)
        assertTrue(h.scroll.follow.isFollowing)
        val overhang = h.list.layoutInfo.lastItemOverhangPx(h.baseBottomPx.toFloat()) ?: Float.POSITIVE_INFINITY
        assertTrue("关闭置顶+开启跟随时应直接贴底，实际 overhang=$overhang", overhang <= 4f)
    }
}
