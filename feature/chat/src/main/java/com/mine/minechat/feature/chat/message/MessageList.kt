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

/**
 * 消息列表（2026-11-05 重构：无状态跟随，rikkahub 同构）。
 *
 * **滚动语义全貌**（不再有指令机器/跟随状态机/保底器/读位闸）：
 * - 跟随 = [isAtBottom]（无状态几何，见 [MessageListScrollEffects]）；
 * - 自动钉底 = 一个布局观察效应（在底部就钉）；
 * - 显式滚动（FAB/发送/定位）= 直接 `scrollToItem`；
 * - 展开收起/图片落地/流式增长/底栏增减 = 全部由同一个布局观察效应覆盖。
 *
 * 保留的产品语义：
 * - [savedScroll] 会话位置记忆（像素级 index+offset；贴底哨兵切回直接钉底）；
 * - [foldHeld] 完成折盒延后（D2：生成结束那拍用户还在展开态读 ⇒ 推迟折盒到收起为止）；
 * - [MessageListBody] 壳（公式测量器/读位通道下发 + FAB）。
 */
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
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val sid = sessionId.orEmpty()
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

    // 完成折盒延后（D2）：只在「生成刚结束、用户还在读」的窗口里生效；
    // 读位一结束（收起卡）立即放行折叠。折盒范围不变，只是把那一刻推后。
    var foldHeld by remember(messages.lastOrNull()?.id) { mutableStateOf(false) }
    LaunchedEffect(generating) {
        if (generating) foldHeld = false else foldHeld = readingState.isReading
    }
    LaunchedEffect(readingState.isReading) {
        if (!readingState.isReading) foldHeld = false
    }

    // 贴底锚线（视口底 − 底部 contentPadding）：isAtBottom / FAB / 记录共用
    val density = LocalDensity.current
    val bottomPaddingPx = with(density) {
        (Dimens.spacingL + listBottomSpacingAboveInput + innerPadding.calculateBottomPadding()).toPx()
    }

    // 全部滚动副作用（自动跟随 / IME / 记录 / 定位 / 发送回底 / 预取）
    val positioned = remember { mutableStateOf(false) }
    MessageListScrollEffects(
        listState = listState, sid = sid, messageCount = messages.size,
        savedScroll = savedScroll, bottomPaddingPx = bottomPaddingPx,
        awaitingFirstToken = awaitingFirstToken,
        hasOlder = hasOlder, onLoadOlder = onLoadOlder,
        positioned = positioned,
    )

    // 「回到底部」FAB：最近滚动过 + 不在底部（流式钉底的瞬时离底不点亮它）
    val recentScroll = rememberRecentScroll(listState)
    val fabVisible = recentScroll && !listState.isAtBottom(bottomPaddingPx)

    MessageListBody(
        listState = listState,
        innerPadding = innerPadding, contentTopInset = contentTopInset,
        listAnchor = listAnchor,
        fabVisible = fabVisible,
        onJumpToBottom = {
            followEpoch++ // 内层预览恢复跟尾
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
