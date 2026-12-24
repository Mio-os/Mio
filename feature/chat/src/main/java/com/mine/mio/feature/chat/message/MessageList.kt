package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import com.mine.mio.feature.chat.viewstate.TailScrollOffset
import com.mine.mio.feature.chat.viewstate.initialMessageListPosition
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.PaddingValues
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.voice.LocalTtsPlayback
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
    val skipInitialIndicatorEnter: Boolean = false,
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

// 消息条目操作回调束（收口零散的气泡操作回调）。
@Immutable
internal data class MessageListActions(
    val onRegenerate: (String) -> Unit = {},
    val onSwipeVersion: (String, Int) -> Unit = { _, _ -> },
    val onDelete: (String) -> Unit = {},
    val onEdit: (String, String) -> Unit = { _, _ -> },
    val onUnfoldSummary: (String) -> Unit = {},
    val onExpandEdit: ((String, String) -> Unit)? = null,
)

// 单调会话槽位代次：常驻 MessageList 每次切会话自增 1，供条目内 rememberSaveable（如摘要展开态）在切会话时复位、同会话滚屏时保活。
internal val LocalMessageListEpoch = compositionLocalOf { 0L }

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
    // 逻辑槽位实例键：新会话首发转正（null → realId）沿用同一 instanceKey，切会话仅切换会话态而保留常驻 LazyColumn 槽池。
    instanceKey: Any? = sessionId,
    savedScroll: SavedScrollStore? = null,
    contentTopInset: Dp = 0.dp,
    readOnly: Boolean = false,
    restoreCold: Boolean = false,
    sentMessageId: String? = null,
) {
    val generating = generation.generating
    val newerCount = paging.newerCount
    val density = LocalDensity.current
    val sid = sessionId.orEmpty()
    val epochTracker = remember { MessageListEpochTracker(instanceKey) }
    val sessionEpoch = epochTracker.sync(instanceKey)
    val interaction = remember(instanceKey, readOnly) { if (readOnly) null else MessageInteractionState() }
    if (interaction != null) KeepInlineSelectionOnCurrentMessage(interaction, messages)
    val saved = remember(instanceKey) { savedScroll?.get(sid) }
    val anchorDataIndex = saved?.dataIndexOf(messages)
    val restoreBlock = saved?.block
    val readOffset = if (anchorDataIndex != null) saved.offset else 0
    val positions = remember(instanceKey) { BodyReadPositions() }
    // 首挂即锁定初始化模式：冷恢复或跟底离场返程（SavedScroll.Bottom）直接以最新底构造 LazyListState，
    // 历史读位返程命中常驻 sessionListStates 时零重建复用，避免重新测量与滚动跳变。
    val mountRestoreBottom = remember(instanceKey) { restoreCold || (saved != null && saved.anchorId.isEmpty() && newerCount == 0) }
    val coldTail = mountRestoreBottom && newerCount == 0 && anchorDataIndex == null
    val rows = remember(messages.size) { List(messages.size) { MessageReadRow(it) } }
    val readIndex = anchorDataIndex
    val initial = initialMessageListPosition(rows.size, readIndex, readOffset, coldTail)
    // 单一常驻 LazyListState 配合常驻 LazyColumn：切会话时通过同步 requestScrollToItem 立即落位并清空动画器，
    // 绝不替换 LazyListState 实例，保证 SubcomposeLayoutState 复用槽池与 LazyLayoutPrefetchState 全程热保活且零旧项残留。
    val listState = remember { LazyListState(initial.index, initial.offset) }
    val scrollTargetTracker = remember { SessionScrollJumpTracker(instanceKey) }
    if (scrollTargetTracker.shouldJump(instanceKey)) {
        SideEffect {
            listState.requestScrollToItem(initial.index, initial.offset)
        }
    }
    val scope = rememberCoroutineScope()
    val followState = remember(instanceKey) {
        FollowState(
            detachBandPx = with(density) { FollowBandDp.toPx() },
            attachBandPx = with(density) { AttachBandDp.toPx() },
        ).also {
            if (anchorDataIndex != null) it.startDetached()
        }
    }
    val touchFlag = remember(instanceKey) { ListTouchFlag() }
    val scroll = remember(listState, followState) { MessageScrollController(listState, followState, touchFlag) }
    val ttsController = LocalTtsPlayback.current
    val ttsState = ttsController?.state?.collectAsStateWithLifecycle()?.value

    val scrollTraceOn = rememberScrollTraceProbeEnabled().value
    val probeSlot = if (scrollTraceOn) remember(instanceKey) { ChatScrollProbe.nextSlot() } else 0
    if (scrollTraceOn) {
        ChatScrollProbe.ev("restore", slot = probeSlot) {
            "saved=${saved?.let { if (it.anchorId.isEmpty()) "Bottom" else "${it.anchorId.takeLast(6)}:${it.offset}" } ?: "null"} " +
                "anchorIdx=$anchorDataIndex initIdx=${initial.index} initOff=${initial.offset} " +
                "size=${messages.size} part=${restoreBlock?.part} block=${restoreBlock?.ordinal} mode=${if (anchorDataIndex != null) "D" else "F"}"
        }
        SideEffect { ChatScrollProbe.ev("ML重组", slot = probeSlot) }
        DisposableEffect(instanceKey) { onDispose { ChatScrollProbe.ev("slot销毁", slot = probeSlot) } }
    }

    val bottomPaddingPx = with(density) { bottomAnchorPadding(innerPadding).toPx() }
    val peekMaxPx = with(density) { TopStageMaxPeekDp.roundToPx() }
    val listAnchor = remember(scroll) {
        ListAnchor(
            onRead = scroll::read,
            onExpand = scroll::onManualExpand,
        )
    }

    val selecting = interaction?.active != null
    LaunchedEffect(selecting) { if (selecting) scroll.read() }

    // 全部滚动副作用（跟随态 + 置顶舞台 / 主动钉底 / 记录 / 新消息 / 预取）——回底只挂用户显式意图
    ChatScrollProbe.padding(bottomPaddingPx)
    MessageListScrollEffects(
        scroll = scroll,
        sid = sid, instanceKey = instanceKey, savedScroll = savedScroll, probeSlot = probeSlot,
        bottomPaddingPx = bottomPaddingPx,
        sentMessageId = sentMessageId,
        hasNewer = newerCount > 0,
        positions = positions, messages = messages, rows = rows,
        autoScroll = config.autoScroll,
        pinUserMessage = config.pinUserMessage,
        peekMaxPx = peekMaxPx,
    )

    // 等待指示器唯一真相：响应等待模型首字（纯转圈）、前台触顶压缩阻塞态（副色文案）或网络瞬态重试（红字）；
    // 回合顶栏右侧「流程」胶囊正在运行且无重试/压缩提示时互斥卸载尾行转圈，杜绝同帧双活进度指示器。
    val compactingStatus = compactingStatusOf(generation.activityLabel)
    val awaiting = generation.awaitingFirstToken || generation.retrying != null || compactingStatus != null
    val awaitingRetry = generation.retrying?.let { retryLabel(it.attempt, it.maxAttempts, it.reason) }
    val turnCache = remember(instanceKey) { TurnPresentationCache() }
    val turnPresentations = remember(
        turnCache, messages, preparedMessages, generating, newerCount,
        config.assistantHeader, config.userAvatar, config.avatarSurge, config.modelName, config.modelWireName,
        config.modelIndex, config.markdownEnabled,
    ) {
        turnCache.resolve(
            messages = messages,
            preparedMessages = preparedMessages,
            generating = generating && newerCount == 0,
            newerCount = newerCount,
            config = config,
        )
    }
    val liveProcessActive = remember(turnPresentations, messages, generating, newerCount) {
        hasActiveTurnHeaderProcess(
            presentations = turnPresentations,
            messages = messages,
            generating = generating && newerCount == 0,
            newerCount = newerCount,
        )
    }
    val suppressTailIndicator = liveProcessActive && awaitingRetry == null && compactingStatus == null

    val hasUserMessage = paging.hasOlder || messages.any { it.role == ChatRole.User }
    var pendingRegenerateId by remember(instanceKey) { mutableStateOf<String?>(null) }
    val latestActions by rememberUpdatedState(actions)
    val latestMessages by rememberUpdatedState(messages)
    val latestTurns by rememberUpdatedState(turnPresentations)
    val latestNewerCount by rememberUpdatedState(newerCount)
    val hasExpandEdit = actions.onExpandEdit != null
    // 保持会话期内恒定回调束引用：流式输出或消息尾部追加时不再重建 gatedActions，使屏幕内历史可见气泡稳定跳过重组。
    val gatedActions = remember(instanceKey, hasExpandEdit) {
        MessageListActions(
            onRegenerate = { messageId ->
                val msgs = latestMessages
                val idx = msgs.indexOfFirst { it.id == messageId }
                val turnEnd = latestTurns.getOrNull(idx)?.turnEndIndex?.takeIf { it >= idx } ?: idx
                val hasDownstream = idx >= 0 && (turnEnd < msgs.lastIndex || latestNewerCount > 0)
                if (hasDownstream) pendingRegenerateId = messageId else latestActions.onRegenerate(messageId)
            },
            onSwipeVersion = { id, dir -> latestActions.onSwipeVersion(id, dir) },
            onDelete = { id -> latestActions.onDelete(id) },
            onEdit = { id, text -> latestActions.onEdit(id, text) },
            onUnfoldSummary = { id -> latestActions.onUnfoldSummary(id) },
            onExpandEdit = if (hasExpandEdit) {
                { id, text -> latestActions.onExpandEdit?.invoke(id, text) }
            } else {
                null
            },
        )
    }

    // content lambda 驻留（键 = 真正进条目的输入）：MessageList 域内其余状态翻转（读位起落/跟随翻转）
    // 不再重建 itemProvider ⇒ 可见项零重组合；键判等同值即命中（值语义，compose_stability.conf 同口径）
    val listContent: LazyListScope.() -> Unit = remember(
        messages, preparedMessages, turnPresentations, versions, generating, newerCount, hasUserMessage, rows, saved?.anchorId, restoreBlock,
        config, ttsController, ttsState, gatedActions,
        awaiting, awaitingRetry, compactingStatus, suppressTailIndicator, generation.skipInitialIndicatorEnter, probeSlot, readOnly,
    ) {
        {
            messageItems(
                messages = messages, preparedMessages = preparedMessages, versions = versions,
                generating = generating && newerCount == 0,
                sessionBusy = generating,
                hasUserMessage = hasUserMessage,
                newerCount = newerCount,
                rows = rows,
                turnPresentations = turnPresentations,
                restoredAnchorId = saved?.anchorId, restoredBlock = restoreBlock,
                config = config,
                actions = gatedActions,
                ttsController = ttsController,
                ttsState = ttsState,
                awaiting = awaiting && newerCount == 0,
                awaitingRetry = awaitingRetry,
                awaitingStatus = compactingStatus,
                skipInitialIndicatorEnter = generation.skipInitialIndicatorEnter,
                suppressTailIndicator = suppressTailIndicator,
                probeSlot = probeSlot,
                readOnly = readOnly,
            )
        }
    }

    val confirmTargetId = pendingRegenerateId
    if (confirmTargetId != null) {
        val targetIdx = messages.indexOfFirst { it.id == confirmTargetId }
        val downstreamCount = if (targetIdx >= 0) (messages.lastIndex - targetIdx) + newerCount else 0
        ConfirmDialog(
            title = stringResource(R.string.chat_regenerate_confirm_title),
            message = if (newerCount > 0 || downstreamCount <= 0) {
                stringResource(R.string.chat_regenerate_confirm_message_all)
            } else {
                stringResource(R.string.chat_regenerate_confirm_message_count, downstreamCount)
            },
            confirmLabel = stringResource(R.string.chat_regenerate_confirm_action),
            confirmColor = MaterialTheme.textColors.danger,
            onConfirm = {
                pendingRegenerateId = null
                actions.onRegenerate(confirmTargetId)
            },
            onDismiss = { pendingRegenerateId = null },
        )
    }

    val initialColdTail = remember(instanceKey) { initial.offset == TailScrollOffset }
    CompositionLocalProvider(LocalMessageListEpoch provides sessionEpoch) {
        MessageListBody(
            scroll = scroll,
            innerPadding = innerPadding, contentTopInset = contentTopInset,
            listAnchor = listAnchor, probeSlot = probeSlot, positions = positions,
            rows = rows, coldTail = initialColdTail,
            hasOlder = paging.hasOlder, hasNewer = newerCount > 0, loadingOlder = paging.loadingOlder,
            onLoadPage = paging.onLoadPage,
            onWarmPages = paging.onWarmPages,
            onJumpToBottom = {
                ChatScrollProbe.ev("fab onClick") {
                    "newer=$newerCount req=${scroll.requestedBottom} phase=${scroll.phase} uScr=${scroll.userScrolling} prog=${listState.isScrollInProgress} rows=${rows.size} msgs=${messages.size} idx=${listState.firstVisibleItemIndex} off=${listState.firstVisibleItemScrollOffset}"
                }
                scope.launch { scroll.jumpToBottom() }
                if (newerCount > 0) {
                    ChatScrollProbe.ev("fab jumpToLatest") { "newer=$newerCount" }
                    paging.onJumpToLatest()
                }
            },
            modifier = modifier,
            interaction = interaction,
            messageBubbleVisible = config.messageBubble,
            content = listContent,
        )
    }
}

private class MessageListEpochTracker(initialKey: Any?) {
    private var lastKey: Any? = initialKey
    private var epoch: Long = 1L

    fun sync(currentKey: Any?): Long {
        if (currentKey != lastKey) {
            lastKey = currentKey
            epoch += 1L
        }
        return epoch
    }
}

private class SessionScrollJumpTracker(initialKey: Any?) {
    private var lastKey: Any? = initialKey

    fun shouldJump(currentKey: Any?): Boolean {
        if (currentKey != lastKey) {
            lastKey = currentKey
            return true
        }
        return false
    }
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
            versions = mapOf("u1" to listOf("u1"), "a1" to listOf("a1")),
            generation = MessageGenerationState(generating = true, awaitingFirstToken = true),
        )
    }
}
