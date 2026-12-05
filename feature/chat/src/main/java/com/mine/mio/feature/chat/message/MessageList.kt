package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.PaddingValues
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMessage
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.voice.LocalTtsPlayback
import com.mine.mio.feature.chat.component.LocalDepartureRead
import kotlinx.coroutines.launch

// 消息列表（正向布局 + 跟随态机，2026-11-09 弃 reverseLayout 重写）：新内容在底、锚定边 = 首可见项顶边
// ⇒ 读位物理冻结零机器；跟随 = 主动贴底（增长/IME/新消息按探出量补滚，晚到的只有新内容）。
// 首帧即就位（无事后追打）、程序滚动只有显式意图 + 跟随钉底。保留产品语义：savedScroll 会话位置记忆、
// MessageListBody 壳（读位事件下发 + FAB）。
// 列表底部在输入框上方额外留白（最后一条消息停在输入框上方 32dp）
internal val listBottomSpacingAboveInput = 32.dp

// 底锚线 contentPadding（Body 布局与 Effects 锚线读数两处同源；锚线 = 视口底 − 此值）
internal fun bottomAnchorPadding(inner: PaddingValues): Dp =
    Dimens.spacingL + listBottomSpacingAboveInput + inner.calculateBottomPadding()

// 列表生成指示态（收口零散的 5 个流式/重试参数）。
@Immutable
internal data class MessageGenerationState(
    val generating: Boolean = false,
    val awaitingFirstToken: Boolean = false,
    val flowNode: String? = null,
    val activityLabel: String? = null,
    val retrying: AgentRetry? = null,
)

// 列表历史分页窗口态与加载回调（收口零散的 6 个分页参数）。
@Immutable
internal data class MessagePagingState(
    val hasOlder: Boolean = false,
    val newerCount: Int = 0,
    val loadingOlder: Boolean = false,
    val onLoadPage: (Boolean) -> Unit = {},
    val onWarmPages: (Boolean) -> Unit = {},
    val onJumpToLatest: () -> Unit = {},
)

// 消息条目操作回调束（收口零散的 5 个气泡操作回调）。
@Immutable
internal data class MessageListActions(
    val onRegenerate: (String) -> Unit = {},
    val onSwipeVersion: (String, Int) -> Unit = { _, _ -> },
    val onDelete: (String) -> Unit = {},
    val onEdit: (String, String) -> Unit = { _, _ -> },
    val onExpandEdit: ((String, String) -> Unit)? = null,
)

@Composable
internal fun MessageList(
    messages: List<ChatMessage>,
    versions: Map<String, List<String>> = emptyMap(),
    preparedMessages: Map<String, PreparedMessage> = emptyMap(),
    generation: MessageGenerationState = MessageGenerationState(),
    paging: MessagePagingState = MessagePagingState(),
    actions: MessageListActions = MessageListActions(),
    modifier: Modifier = Modifier,
    innerPadding: PaddingValues = PaddingValues(0.dp),
    config: MessageDisplayConfig = MessageDisplayConfig(),
    sessionId: String? = null,
    savedScroll: SavedScrollStore? = null,
    contentTopInset: Dp = 0.dp,
    readOnly: Boolean = false,
    restoreCold: Boolean = false,
    sentMessageId: String? = null,
) = key(sessionId) {
    val generating = generation.generating
    val newerCount = paging.newerCount
    val density = LocalDensity.current
    val sid = sessionId.orEmpty()
    val interaction = remember(sid, readOnly) { if (readOnly) null else MessageInteractionState() }
    if (interaction != null) KeepInlineSelectionOnCurrentMessage(interaction, messages)
    val departure = LocalDepartureRead.current
    val saved = remember(sid) { if (departure == null) savedScroll?.get(sid) else departure.resolve(messages) }
    val anchorDataIndex = saved?.dataIndexOf(messages)
    val restoreBlock = saved?.block
    val readOffset = if (anchorDataIndex != null) saved.offset else 0
    val positions = remember { BodyReadPositions() }
    // 首挂即锁定初始化模式：restoreCold 只决定初次挂载时是否绕过 SaveableStateHolder 构造新 LazyListState，
    // 绝不能随 LocalNavForeground 离场翻转在线切换 if/else 分支，避免双击进 Home 首帧把在用 listState 换掉导致背景瞬移。
    val mountRestoreCold = remember(sid) { restoreCold }
    val coldTail = mountRestoreCold && newerCount == 0 && anchorDataIndex == null
    val plannedRows = remember(messages.size) { List(messages.size) { MessageReadRow(it) } }
    val readIndex = anchorDataIndex
    val departedRow = remember(departure, plannedRows) {
        departure?.takeIf { it.position.anchorId == saved?.anchorId }?.let { read -> plannedRows.indexOfFirst { it.key(messages) == read.rowKey } }?.takeIf { it >= 0 }
    }
    val initial = if (departedRow != null && departure != null) InitialMessageListPosition(departedRow, departure.rowOffset)
        else initialMessageListPosition(plannedRows.size, readIndex, readOffset, coldTail)
    val listState = if (mountRestoreCold) {
        remember(sid) { LazyListState(initial.index, initial.offset) }
    } else {
        rememberLazyListState(initial.index, initial.offset)
    }
    val scope = rememberCoroutineScope()
    val followState = remember {
        FollowState(
            detachBandPx = with(density) { FollowBandDp.toPx() },
            attachBandPx = with(density) { AttachBandDp.toPx() },
        ).also {
            if (anchorDataIndex != null && departure != null) it.restoreRead(departure.following)
            else if (anchorDataIndex != null) it.startDetached()
        }
    }
    val touchFlag = remember { ListTouchFlag() }
    val scroll = remember(listState, followState) { MessageScrollController(listState, followState, touchFlag) }
    val pageWindow = rememberPageRowWindow(
        plannedRows, messages, listState, newerCount,
        fastForward = (scroll.requestedBottom || scroll.topStage.programmaticScrolling || scroll.topStage.pinned) && newerCount == 0,
    )
    val rows = pageWindow.rows
    val ttsController = LocalTtsPlayback.current
    val ttsState = ttsController?.state?.collectAsStateWithLifecycle()?.value

    val scrollTraceOn = rememberScrollTraceProbeEnabled().value
    val probeSlot = if (scrollTraceOn) remember { ChatScrollProbe.nextSlot() } else 0
    if (scrollTraceOn) {
        ChatScrollProbe.ev("restore", slot = probeSlot) {
            "saved=${saved?.let { if (it.anchorId.isEmpty()) "Bottom" else "${it.anchorId.takeLast(6)}:${it.offset}" } ?: "null"} " +
                "anchorIdx=$anchorDataIndex initIdx=${initial.index} initOff=${initial.offset} " +
                "size=${messages.size} part=${restoreBlock?.part} block=${restoreBlock?.ordinal} mode=${if (anchorDataIndex != null) "D" else "F"}"
        }
        SideEffect { ChatScrollProbe.ev("ML重组", slot = probeSlot) }
        DisposableEffect(Unit) { onDispose { ChatScrollProbe.ev("slot销毁", slot = probeSlot) } }
    }

    val bottomPaddingPx = with(density) { bottomAnchorPadding(innerPadding).toPx() }
    val peekMaxPx = with(density) { TopStageMaxPeekDp.roundToPx() }
    val listAnchor = remember(scroll) {
        ListAnchor(
            onRead = scroll::read,
            onExpansionStart = scroll::beginExpansion,
            onCollapseStart = scroll::beginCollapse,
        )
    }

    val selecting = interaction?.active != null
    LaunchedEffect(selecting) { if (selecting) scroll.read() }

    // 全部滚动副作用（跟随态 + 置顶舞台 / 主动钉底 / 记录 / 新消息 / 预取）——回底只挂用户显式意图
    ChatScrollProbe.padding(bottomPaddingPx)
    MessageListScrollEffects(
        scroll = scroll,
        sid = sid, savedScroll = savedScroll, probeSlot = probeSlot,
        bottomPaddingPx = bottomPaddingPx,
        sentMessageId = sentMessageId,
        hasNewer = newerCount > 0, rowsPending = pageWindow.pending,
        positions = positions, messages = messages, rows = rows, restoredPosition = saved,
        autoScroll = config.autoScroll,
        pinUserMessage = config.pinUserMessage,
        peekMaxPx = peekMaxPx,
    )

    // 等待指示器唯一真相：本轮模型请求在途尚未首响应，或处于钩子/自动化等内核活动阶段。
    val awaiting = generation.awaitingFirstToken || !generation.activityLabel.isNullOrBlank()
    val awaitingLabel = generation.flowNode ?: generation.activityLabel
    val awaitingRetry = generation.retrying?.let { retryLabel(it.attempt, it.maxAttempts, it.reason) }

    // content lambda 驻留（键 = 真正进条目的输入）：MessageList 域内其余状态翻转（读位起落/跟随翻转）
    // 不再重建 itemProvider ⇒ 可见项零重组合；键判等同值即命中（值语义，compose_stability.conf 同口径）
    val listContent: LazyListScope.() -> Unit = remember(
        messages, preparedMessages, versions, generating, newerCount, rows, saved?.anchorId, restoreBlock,
        config, ttsController, ttsState, actions,
        awaiting, awaitingLabel, awaitingRetry, probeSlot, readOnly,
    ) {
        {
            messageItems(
                messages = messages, preparedMessages = preparedMessages, versions = versions,
                generating = generating && newerCount == 0, newerCount = newerCount,
                rows = rows, restoredAnchorId = saved?.anchorId, restoredBlock = restoreBlock,
                config = config,
                actions = actions,
                ttsController = ttsController,
                ttsState = ttsState,
                awaiting = awaiting && newerCount == 0,
                awaitingNode = awaitingLabel,
                awaitingRetry = awaitingRetry,
                probeSlot = probeSlot,
                readOnly = readOnly,
            )
        }
    }

    val initialColdTail = remember(sid) { initial.offset == TailScrollOffset }
    MessageListBody(
        scroll = scroll,
        innerPadding = innerPadding, contentTopInset = contentTopInset,
        listAnchor = listAnchor, probeSlot = probeSlot, positions = positions,
        rows = rows, coldTail = initialColdTail, pagePending = pageWindow.pending,
        hasOlder = paging.hasOlder, hasNewer = newerCount > 0, loadingOlder = paging.loadingOlder,
        onLoadPage = paging.onLoadPage,
        onWarmPages = paging.onWarmPages,
        onJumpToBottom = {
            ChatScrollProbe.ev("fab onClick") {
                "newer=$newerCount pend=${pageWindow.pending} req=${scroll.requestedBottom} phase=${scroll.phase} uScr=${scroll.userScrolling} prog=${listState.isScrollInProgress} rows=${rows.size}/${plannedRows.size} msgs=${messages.size} idx=${listState.firstVisibleItemIndex} off=${listState.firstVisibleItemScrollOffset}"
            }
            scope.launch { scroll.jumpToBottom() }
            if (newerCount > 0) {
                ChatScrollProbe.ev("fab jumpToLatest") { "newer=$newerCount" }
                paging.onJumpToLatest()
            }
        },
        modifier = modifier,
        interaction = interaction,
        content = listContent,
    )
}

@Preview(showBackground = true, heightDp = 600)
@Composable
private fun MessageListPreview() {
    MioTheme {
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
            versions = mapOf("a1" to listOf("a1", "a2", "a3")),
            generation = MessageGenerationState(generating = true, awaitingFirstToken = true),
        )
    }
}
