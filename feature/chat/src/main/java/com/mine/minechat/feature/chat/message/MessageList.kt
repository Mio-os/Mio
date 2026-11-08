package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.PaddingValues
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.voice.LocalTtsPlayback
import com.mine.minechat.feature.chat.voice.TtsPlaybackPhase
import com.mine.minechat.feature.chat.voice.TtsPlaybackState
import kotlinx.coroutines.launch

// 消息列表（反转布局 + 跟随态机）：原点 = index 0 = 视觉底；首帧即就位（无事后追打）、
// 程序滚动只有显式意图且让位手势。保留产品语义：savedScroll 会话位置记忆、foldHeld 完成折盒延后、
// MessageListBody 壳（读位通道下发 + FAB）。列表底部在输入框上方额外留白（最后一条消息停在输入框上方 32dp）
internal val listBottomSpacingAboveInput = 32.dp

@Composable
fun MessageList(
    messages: List<ChatMessage>,
    generating: Boolean,
    awaitingFirstToken: Boolean = false,
    awaitingRound: Boolean = false,
    flowNode: String? = null,
    hasOlder: Boolean = false,
    onLoadOlder: () -> Unit = {},
    versions: Map<String, List<String>>,
    skin: DisplaySkinHandle? = null,
    macroEvaluator: DisplayMacroEvaluator? = null,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    innerPadding: PaddingValues = PaddingValues(0.dp),
    config: MessageDisplayConfig = MessageDisplayConfig(),
    sessionId: String? = null,
    savedScroll: SavedScrollStore? = null,
    contentTopInset: Dp = 0.dp,
) {
    val density = LocalDensity.current
    val sid = sessionId.orEmpty()
    // 首帧就位：记忆锚 id → 反转布局下标（数据下标 d ⇒ 布局下标 size-d，index 0 是原点锚）；
    // 无记忆/哨兵/锚失效 → 0（原点 = 视觉底）—— 首次测量即到底，不再事后滚动
    val saved = savedScroll?.get(sid)
    val anchorDataIndex = saved?.dataIndexOf(messages)
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = if (anchorDataIndex != null) messages.size - anchorDataIndex else 0,
        initialFirstVisibleItemScrollOffset = if (saved != null && anchorDataIndex != null) saved.offset else 0,
    )
    val scope = rememberCoroutineScope()
    // 跟随态机 + 触摸标志：程序测「要不要跟随」，触摸测「用户是否在屏」（扫残差的现场闸）
    val followState = remember {
        FollowState(
            detachBandPx = with(density) { FollowBandDp.toPx() },
            attachBandPx = with(density) { AttachBandDp.toPx() },
        ).also { if (anchorDataIndex != null) it.startDetached() }
    }
    val touchFlag = remember { ListTouchFlag() }
    val ttsController = LocalTtsPlayback.current
    val ttsState = ttsController?.state?.collectAsStateWithLifecycle()?.value

    // 读位计数（仅供折盒延后）+ 外层显式滚动世代（内层预览恢复跟尾的信号）
    val readingState = remember { ReadingState() }
    var followEpoch by remember { mutableStateOf(0) }
    val listAnchor = remember {
        ListAnchor(
            onFollowEpoch = { followEpoch },
            onReadingStart = { readingState.add(it) },
            onReadingEnd = { readingState.remove(it) },
            onIsReading = { readingState.isReading },
        )
    }

    // 完成折盒延后（D2）：生成刚结束且用户还在读时推迟折盒，读位一结束立即放行。
    var foldHeld by remember(messages.lastOrNull()?.id) { mutableStateOf(false) }
    LaunchedEffect(generating) {
        if (generating) foldHeld = false else foldHeld = readingState.isReading
    }
    LaunchedEffect(readingState.isReading) {
        if (!readingState.isReading) foldHeld = false
    }

    // 读位 = 显式离底意图（「发送/FAB = 显式回底」的镜像，2026-11-09 用户拍板）：用户点开任何内容卡
    // （折叠行/摘要/触发卡/思考步）在读 ⇒ 立即脱离跟随——流式钉底/扫残差/新消息回原点全部不再拽人；
    // 读位结束不自动复跟（回底只靠用户拉回带内 / FAB / 发送）
    LaunchedEffect(readingState.isReading) {
        if (readingState.isReading) followState.startDetached()
    }

    // 全部滚动副作用（跟随态 / 记录 / 新消息回原点 / 预取）——回底只挂用户显式意图
    val lastMessage = messages.lastOrNull()
    MessageListScrollEffects(
        listState = listState, followState = followState, touchFlag = touchFlag,
        sid = sid, savedScroll = savedScroll,
        lastMessageId = lastMessage?.id,
        // 用户发送判据：末条为用户行且来源 user（程序化轮的 schedule/goal/子代理行不算发送）
        lastIsUserSend = lastMessage?.role == ChatRole.User && lastMessage?.source == MessageSource.USER,
        hasOlder = hasOlder, onLoadOlder = onLoadOlder,
    )

    // 「回到底部」FAB：跟随态脱离即浮现
    val fabVisible = !followState.isFollowing

    MessageListBody(
        listState = listState,
        innerPadding = innerPadding, contentTopInset = contentTopInset,
        listAnchor = listAnchor, touchFlag = touchFlag,
        fabVisible = fabVisible,
        onJumpToBottom = {
            followEpoch++ // 内层预览恢复跟尾
            followState.follow()
            scope.launch { listState.scrollOrYield { scrollToItem(0) } }
        },
        modifier = modifier,
    ) {
        messageItems(
            messages = messages, versions = versions,
            generating = generating, awaitingFirstToken = awaitingFirstToken, awaitingRound = awaitingRound,
            flowNode = flowNode,
            config = config, skin = skin, macroEvaluator = macroEvaluator,
            onRegenerate = onRegenerate, onSwipeVersion = onSwipeVersion,
            onDelete = onDelete, onEdit = onEdit,
            foldHold = foldHeld,
            ttsController = ttsController,
            ttsState = ttsState,
        )
    }
}

@Preview(showBackground = true, heightDp = 600)
@Composable
private fun MessageListPreview() {
    MineChatTheme {
        MessageList(
            messages = listOf(
                ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("你好，帮我分析这段代码"))),
                ChatMessage(
                    "a1", ChatRole.Assistant,
                    listOf(
                        ChatMessagePart.Thinking("先读代码……"),
                        ChatMessagePart.Text("这段代码的问题是……"),
                    ),
                ),
            ),
            generating = true,
            awaitingFirstToken = true,
            versions = mapOf("a1" to listOf("a1", "a2", "a3")),
            onRegenerate = {},
            onSwipeVersion = { _, _ -> },
            onDelete = {},
            onEdit = { _, _ -> },
        )
    }
}
