package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import com.mine.mio.feature.chat.viewstate.TailScrollOffset
import com.mine.mio.feature.chat.viewstate.initialMessageListPosition
import com.mine.mio.feature.chat.voice.LocalTtsPlayback
import kotlinx.coroutines.launch

// 列表底部在输入框上方额外留白（最后一条消息停在输入框上方 32dp）
internal val listBottomSpacingAboveInput = 32.dp
private val ZeroInsetDp = 0.dp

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

// 会话级摘要卡展开态（按 instanceKey 绑定在 MessageList 内）：每个 summaryKey 持有独立 MutableState<Boolean>，
// 切换一张摘要卡实现真正 O(1) 隔离（零 derivedStateOf 全屏重算、零兄弟卡重组）。
@Stable
internal class SummaryExpansionState {
    private val states = HashMap<String, MutableState<Boolean>>()

    fun stateFor(key: String): MutableState<Boolean> =
        states.getOrPut(key) { mutableStateOf(false) }

    fun isExpanded(key: String): Boolean = stateFor(key).value

    fun toggle(key: String): Boolean {
        val holder = stateFor(key)
        val next = !holder.value
        holder.value = next
        return next
    }
}

internal val LocalSummaryExpansionState = compositionLocalOf<SummaryExpansionState?> { null }

@Composable
internal fun MessageList(
    messages: List<ChatMessage>,
    versions: Map<String, List<String>> = emptyMap(),
    preparedMessages: Map<String, PreparedMessage> = emptyMap(),
    generation: MessageGenerationState = MessageGenerationState(),
    paging: MessagePagingState = MessagePagingState(),
    actions: MessageListActions = MessageListActions(),
    modifier: Modifier = Modifier,
    innerPadding: PaddingValues = PaddingValues(ZeroInsetDp),
    config: MessageDisplayConfig = MessageDisplayConfig(),
    sessionId: String? = null,
    // 逻辑槽位实例键：新会话首发转正（null → realId）沿用同一 instanceKey，切会话仅切换会话态而保留常驻 LazyColumn 槽池。
    instanceKey: Any? = sessionId,
    savedScroll: SavedScrollStore? = null,
    contentTopInset: Dp = ZeroInsetDp,
    readOnly: Boolean = false,
    restoreCold: Boolean = false,
    sentMessageId: String? = null,
    active: Boolean = true,
) {
    val generating = generation.generating
    val newerCount = paging.newerCount
    val density = LocalDensity.current
    val sid = sessionId.orEmpty()
    val summaryExpansion = remember(instanceKey) { SummaryExpansionState() }
    val interaction = remember(instanceKey, readOnly) { if (readOnly) null else MessageInteractionState() }
    if (interaction != null) KeepInlineSelectionOnCurrentMessage(interaction, messages)

    // 先算出当前拍平列表行，供首帧位置恢复（精确命中 rowKey / 回退 messageId）与滚动控制共享。
    val messagesRef = RefKey(messages)
    val preparedRef = RefKey(preparedMessages)
    val hasUserMessage = remember(messagesRef, paging.hasOlder) {
        paging.hasOlder || messages.any { it.role == ChatRole.User }
    }
    val turnCache = remember(instanceKey) { TurnPresentationCache() }
    val turnKey = TurnPresentationKey(
        turnCache = turnCache,
        messages = messagesRef,
        preparedMessages = preparedRef,
        generating = generating,
        newerCount = newerCount,
        assistantHeader = config.assistantHeader,
        userAvatar = config.userAvatar,
        avatarSurge = config.avatarSurge,
        modelName = config.modelName,
        modelWireName = config.modelWireName,
        modelIndex = config.modelIndex,
        markdownEnabled = config.markdownEnabled,
    )
    val turnPresentations = remember(turnKey) {
        turnCache.resolve(
            messages = messages,
            preparedMessages = preparedMessages,
            generating = generating && newerCount == 0,
            newerCount = newerCount,
            config = config,
        )
    }
    val turnsRef = RefKey(turnPresentations)
    val rowsCache = remember(instanceKey) { ChatTimelineRowsCache() }
    val rowsKey = TimelineRowsKey(
        rowsCache = rowsCache,
        messages = messagesRef,
        turnPresentations = turnsRef,
        preparedMessages = preparedRef,
        generating = generating,
        newerCount = newerCount,
        hasUserMessage = hasUserMessage,
        markdownEnabled = config.markdownEnabled,
        latexEnabled = config.latexEnabled,
        htmlEnabled = config.htmlEnabled,
        userAvatar = config.userAvatar,
        tokenStats = config.tokenStats,
        readOnly = readOnly,
    )
    val rows = remember(rowsKey) {
        rowsCache.resolve(
            messages = messages,
            turnPresentations = turnPresentations,
            preparedMessages = preparedMessages,
            generating = generating && newerCount == 0,
            newerCount = newerCount,
            hasUserMessage = hasUserMessage,
            config = config,
            readOnly = readOnly,
        )
    }
    val rowsRef = RefKey(rows)
    val liveStatsHolder = remember(instanceKey) { LiveTurnStatsHolder() }
    val activeLiveStats = extractActiveTurnLiveStats(
        turnPresentations = turnPresentations,
        generating = generating,
        newerCount = newerCount,
        tokenStats = config.tokenStats,
    )
    liveStatsHolder.seedInitialIfUnset(activeLiveStats.turnHeadMessageId, activeLiveStats.statsMessage)
    if (liveStatsHolder.hasPendingUpdate(activeLiveStats.turnHeadMessageId, activeLiveStats.statsMessage)) {
        SideEffect {
            liveStatsHolder.commit(activeLiveStats.turnHeadMessageId, activeLiveStats.statsMessage)
        }
    }

    val snapshotCache = remember(instanceKey) { MessageListRenderSnapshotCache() }
    val renderSnapshot = remember(snapshotCache, messagesRef, preparedRef, rowsRef, generating, newerCount) {
        snapshotCache.resolve(
            messages = messages,
            preparedMessages = preparedMessages,
            rows = rows,
            generating = generating,
            newerCount = newerCount,
        )
    }
    val renderMessages = renderSnapshot.messages
    val renderPrepared = renderSnapshot.preparedMessages
    val renderRows = renderSnapshot.rows
    val renderMessagesRef = RefKey(renderMessages)
    val renderPreparedRef = RefKey(renderPrepared)
    val renderRowsRef = RefKey(renderRows)

    val saved = remember(instanceKey) { savedScroll?.get(sid) }
    val anchorRowIndex = saved?.rowIndexOf(renderRows)
    val readOffset = if (anchorRowIndex != null) saved.offset else 0
    val mountRestoreBottom = remember(instanceKey) { restoreCold || (saved != null && saved.anchorId.isEmpty() && newerCount == 0) }
    val coldTail = mountRestoreBottom && newerCount == 0 && anchorRowIndex == null
    val initial = initialMessageListPosition(renderRows.size, anchorRowIndex, readOffset, coldTail)

    // 单一常驻 LazyListState 配合常驻 LazyColumn：仅在 SideEffect 提交期同步落位并记录已提交键。
    val listState = remember { LazyListState(initial.index, initial.offset) }
    val appliedScrollKey = remember { SlotRef<Any?>(instanceKey) }
    if (appliedScrollKey.value != instanceKey) {
        SideEffect {
            appliedScrollKey.value = instanceKey
            listState.requestScrollToItem(initial.index, initial.offset)
        }
    }
    val scope = rememberCoroutineScope()
    val followState = remember(instanceKey) {
        FollowState(
            detachBandPx = with(density) { FollowBandDp.toPx() },
            attachBandPx = with(density) { AttachBandDp.toPx() },
        ).also {
            if (anchorRowIndex != null) it.startDetached()
        }
    }
    val touchFlag = remember(instanceKey) { ListTouchFlag() }
    val scroll = remember(listState, followState) { MessageScrollController(listState, followState, touchFlag) }
    val ttsController = LocalTtsPlayback.current
    val ttsState = ttsController?.state?.collectAsStateWithLifecycle()?.value

    val scrollTraceOn = rememberScrollTraceProbeEnabled().value
    val probeSlot = if (scrollTraceOn) remember(instanceKey) { ChatScrollProbe.nextSlot() } else 0
    if (scrollTraceOn) {
        remember(instanceKey, scrollTraceOn) {
            ChatScrollProbe.ev("restore", slot = probeSlot) {
                "saved=${saved?.let { if (it.anchorId.isEmpty()) "Bottom" else "${it.anchorId.takeLast(6)}:${it.offset}" } ?: "null"} " +
                    "anchorRow=$anchorRowIndex initIdx=${initial.index} initOff=${initial.offset} " +
                    "msgs=${messages.size} rows=${renderRows.size} mode=${if (anchorRowIndex != null) "D" else "F"}"
            }
            true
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

    ChatScrollProbe.padding(bottomPaddingPx)
    MessageListScrollEffects(
        scroll = scroll,
        sid = sid,
        instanceKey = instanceKey,
        savedScroll = savedScroll,
        probeSlot = probeSlot,
        bottomPaddingPx = bottomPaddingPx,
        sentMessageId = sentMessageId,
        hasNewer = newerCount > 0,
        messages = renderMessages,
        rows = renderRows,
        autoScroll = config.autoScroll,
        pinUserMessage = config.pinUserMessage,
        peekMaxPx = peekMaxPx,
        active = active,
    )

    val compactingStatus = compactingStatusOf(generation.activityLabel)
    val awaiting = generation.awaitingFirstToken || generation.retrying != null || compactingStatus != null
    val awaitingRetry = generation.retrying?.let { retryLabel(it.attempt, it.maxAttempts, it.reason) }
    val liveProcessActive = remember(turnsRef, messagesRef, generating, newerCount) {
        hasActiveTurnHeaderProcess(
            presentations = turnPresentations,
            messages = messages,
            generating = generating && newerCount == 0,
            newerCount = newerCount,
        )
    }
    val suppressTailIndicator = liveProcessActive && awaitingRetry == null && compactingStatus == null

    var pendingRegenerateId by remember(instanceKey) { mutableStateOf<String?>(null) }
    val latestActions by rememberUpdatedState(actions)
    val latestMessages by rememberUpdatedState(messages)
    val latestRows by rememberUpdatedState(rows)
    val latestTurns by rememberUpdatedState(turnPresentations)
    val latestNewerCount by rememberUpdatedState(newerCount)
    val latestOnJumpToLatest by rememberUpdatedState(paging.onJumpToLatest)
    val hasExpandEdit = actions.onExpandEdit != null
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

    val listContentKey = MessageListContentKey(
        messages = renderMessagesRef,
        preparedMessages = renderPreparedRef,
        versions = RefKey(versions),
        generating = generating,
        newerCount = newerCount,
        rows = renderRowsRef,
        config = config,
        ttsController = ttsController,
        ttsState = ttsState,
        actions = gatedActions,
        awaiting = awaiting,
        awaitingRetry = awaitingRetry,
        compactingStatus = compactingStatus,
        suppressTailIndicator = suppressTailIndicator,
        skipInitialIndicatorEnter = generation.skipInitialIndicatorEnter,
        probeSlot = probeSlot,
        readOnly = readOnly,
    )
    val listContent: LazyListScope.() -> Unit = remember(listContentKey) {
        {
            messageItems(
                messages = renderMessages,
                preparedMessages = renderPrepared,
                versions = versions,
                generating = generating && newerCount == 0,
                sessionBusy = generating,
                newerCount = newerCount,
                rows = renderRows,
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

    val onJumpToBottom = remember(scroll, scope, listState) {
        {
            val curNewer = latestNewerCount
            ChatScrollProbe.ev("fab onClick") {
                "newer=$curNewer req=${scroll.requestedBottom} phase=${scroll.phase} uScr=${scroll.userScrolling} prog=${listState.isScrollInProgress} rows=${latestRows.size} msgs=${latestMessages.size} idx=${listState.firstVisibleItemIndex} off=${listState.firstVisibleItemScrollOffset}"
            }
            scope.launch { scroll.jumpToBottom() }
            if (curNewer > 0) {
                ChatScrollProbe.ev("fab jumpToLatest") { "newer=$curNewer" }
                latestOnJumpToLatest()
            }
        }
    }

    val initialColdTail = remember(instanceKey) { initial.offset == TailScrollOffset }
    val bodyStreaming = hasActiveStreamingBody(renderRows, generating, newerCount)
    val effectiveSurfaceVisible = effectiveMessageSurfaceVisible(config)
    CompositionLocalProvider(
        LocalSummaryExpansionState provides summaryExpansion,
        LocalLiveTurnStats provides liveStatsHolder,
    ) {
        MessageListBody(
            scroll = scroll,
            innerPadding = innerPadding,
            contentTopInset = contentTopInset,
            listAnchor = listAnchor,
            probeSlot = probeSlot,
            rows = renderRows,
            coldTail = initialColdTail,
            sessionKey = instanceKey,
            generating = generating,
            bodyStreaming = bodyStreaming,
            hasOlder = paging.hasOlder,
            hasNewer = newerCount > 0,
            loadingOlder = paging.loadingOlder,
            onLoadPage = paging.onLoadPage,
            onWarmPages = paging.onWarmPages,
            onJumpToBottom = onJumpToBottom,
            modifier = modifier,
            interaction = interaction,
            messageBubbleVisible = effectiveSurfaceVisible,
            content = listContent,
        )
    }
}

internal fun hasActiveStreamingBody(
    rows: List<ChatTimelineRow>,
    generating: Boolean,
    newerCount: Int,
): Boolean = generating && newerCount == 0 && rows.any { it is ChatTimelineRow.AssistantBubble && it.isMessageActive }

private class SlotRef<T>(var value: T)

@Immutable
private class RefKey<T>(val value: T) {
    override fun equals(other: Any?): Boolean = other is RefKey<*> && value === other.value
    override fun hashCode(): Int = System.identityHashCode(value)
}

private data class TurnPresentationKey(
    val turnCache: TurnPresentationCache,
    val messages: RefKey<List<ChatMessage>>,
    val preparedMessages: RefKey<Map<String, PreparedMessage>>,
    val generating: Boolean,
    val newerCount: Int,
    val assistantHeader: com.mine.mio.core.model.AssistantHeaderDisplay,
    val userAvatar: Boolean,
    val avatarSurge: Boolean,
    val modelName: String,
    val modelWireName: String,
    val modelIndex: MessageModelIndex,
    val markdownEnabled: Boolean,
)

private data class TimelineRowsKey(
    val rowsCache: ChatTimelineRowsCache,
    val messages: RefKey<List<ChatMessage>>,
    val turnPresentations: RefKey<List<TurnRowPresentation>>,
    val preparedMessages: RefKey<Map<String, PreparedMessage>>,
    val generating: Boolean,
    val newerCount: Int,
    val hasUserMessage: Boolean,
    val markdownEnabled: Boolean,
    val latexEnabled: Boolean,
    val htmlEnabled: Boolean,
    val userAvatar: Boolean,
    val tokenStats: Boolean,
    val readOnly: Boolean,
)

private data class MessageListContentKey(
    val messages: RefKey<List<ChatMessage>>,
    val preparedMessages: RefKey<Map<String, PreparedMessage>>,
    val versions: RefKey<Map<String, List<String>>>,
    val generating: Boolean,
    val newerCount: Int,
    val rows: RefKey<List<ChatTimelineRow>>,
    val config: MessageDisplayConfig,
    val ttsController: com.mine.mio.core.audio.TtsPlaybackController?,
    val ttsState: com.mine.mio.core.audio.TtsPlaybackState?,
    val actions: MessageListActions,
    val awaiting: Boolean,
    val awaitingRetry: String?,
    val compactingStatus: String?,
    val suppressTailIndicator: Boolean,
    val skipInitialIndicatorEnter: Boolean,
    val probeSlot: Int,
    val readOnly: Boolean,
)

@Preview(showBackground = true, heightDp = 600)
@Composable
private fun MessageListPreview() {
    MioTheme {
        MessageList(
            messages = listOf(
                ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("你好，帮我分析这段代码"))),
                ChatMessage(
                    "a1",
                    ChatRole.Assistant,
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
