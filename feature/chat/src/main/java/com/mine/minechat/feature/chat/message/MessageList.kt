package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.voice.LocalTtsPlayback
import com.mine.minechat.feature.chat.voice.TtsPlaybackPhase
import com.mine.minechat.feature.chat.voice.TtsPlaybackState
import kotlinx.coroutines.launch

// 消息列表（跟随态机）：首帧即就位（无事后追打）、跟随只由「用户把列表拉走/拉回」驱动。
// 保留产品语义：savedScroll 会话位置记忆、foldHeld 完成折盒延后、MessageListBody 壳（读位通道下发 + FAB）。
// 列表底部在输入框上方额外留白（最后一条消息停在输入框上方 32dp）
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
    val saved = savedScroll?.get(sid)
    // 首帧就位：有记忆回记忆位置，无记忆直接以窗口末尾起 —— 首次测量即到底，不再事后滚动
    val restored = saved?.takeIf { it != SavedScroll.Bottom && it.index in messages.indices }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = restored?.index ?: messages.size,
        initialFirstVisibleItemScrollOffset = restored?.offset ?: 0,
    )
    val scope = rememberCoroutineScope()
    // 跟随态 + 触摸标志：程序测「要不要跟随」，触摸测「用户是否在屏」（迟到钉底的作废依据）
    val followState = remember {
        FollowState(
            detachBandPx = with(density) { FollowBandDp.toPx() },
            attachBandPx = with(density) { AttachBandDp.toPx() },
        ).also { if (restored != null) it.startDetached() }
    }
    val touchFlag = remember { ListTouchFlag() }
    val ttsController = LocalTtsPlayback.current
    val ttsState = ttsController?.state?.collectAsStateWithLifecycle()?.value

    // 读位计数（仅供折盒延后）+ 外层显式滚动世代（内层预览恢复跟尾的信号）
    val readingState = remember { ReadingState() }
    var followEpoch by remember { mutableIntStateOf(0) }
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

    // 贴底锚线（视口底 − 底部 contentPadding）：isAtBottom / FAB / 记录共用
    val bottomPaddingPx = with(density) {
        (Dimens.spacingL + listBottomSpacingAboveInput + innerPadding.calculateBottomPadding()).toPx()
    }

    // 全部滚动副作用（跟随态 / IME / 记录 / 发送回底 / 预取）
    val positioned = remember { mutableStateOf(false) }
    MessageListScrollEffects(
        listState = listState, followState = followState, touchFlag = touchFlag,
        sid = sid, savedScroll = savedScroll, bottomPaddingPx = bottomPaddingPx,
        awaitingFirstToken = awaitingFirstToken,
        hasOlder = hasOlder, onLoadOlder = onLoadOlder,
        positioned = positioned,
    )

    // 「回到底部」FAB：跟随态脱离即浮现（不用「最近滚动过」窗口猜）
    val fabVisible = !followState.isFollowing

    MessageListBody(
        listState = listState,
        innerPadding = innerPadding, contentTopInset = contentTopInset,
        listAnchor = listAnchor, touchFlag = touchFlag,
        fabVisible = fabVisible,
        onJumpToBottom = {
            followEpoch++ // 内层预览恢复跟尾
            followState.follow()
            scope.launch { listState.scrollToItem(listState.layoutInfo.totalItemsCount + 4) }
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