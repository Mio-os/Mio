package com.mine.mio.feature.chat.message.run

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.FlowExecutionStatus
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import com.mine.mio.feature.chat.component.LocalDepartureRead
import com.mine.mio.feature.chat.component.LocalFlowRuns
import com.mine.mio.feature.chat.component.flowRunsByMessage
import com.mine.mio.feature.chat.message.*
import com.mine.mio.feature.chat.message.parts.LocalMessageSurfaceVisible
import com.mine.mio.feature.chat.message.presentation.ConsumerKey
import com.mine.mio.feature.chat.voice.LocalTtsPlayback
import java.util.concurrent.atomic.AtomicLong

private val RunTimelineConsumerIds = AtomicLong()

/**
 * 新时间线主容器：单层外层 LazyColumn，每条用户消息 = 1 个 UserBubble，每次 Agent Run = 1 个真实 RunBubble。
 */
@Composable
internal fun ConversationTimeline(
    messages: List<ChatMessage>,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    awaitingRound: Boolean,
    flowNode: String?,
    retrying: AgentRetry?,
    hasOlder: Boolean,
    newerCount: Int,
    loadingOlder: Boolean,
    onLoadPage: (Boolean) -> Unit,
    onWarmPages: (Boolean) -> Unit,
    onJumpToLatest: () -> Unit,
    versions: Map<String, List<String>>,
    skin: DisplaySkinHandle?,
    macroEvaluator: DisplayMacroEvaluator?,
    actions: RunMessageActions,
    modifier: Modifier,
    innerPadding: PaddingValues,
    config: MessageDisplayConfig,
    sessionId: String?,
    savedScroll: SavedScrollStore?,
    contentTopInset: Dp,
    readOnly: Boolean,
    sentMessageId: String?,
) {
    val sid = sessionId.orEmpty()
    val consumer = remember(sid) { ConsumerKey("run-timeline:$sid:${RunTimelineConsumerIds.incrementAndGet()}", 1L) }
    val departure = LocalDepartureRead.current
    val recovery = LocalHomeTextRecovery.current
    val streamForeground = rememberStreamForeground()
    val docSnap = rememberRunDocuments(
        messages = messages,
        generating = generating,
        awaiting = awaitingFirstToken || awaitingRound,
        sessionId = sid,
        newerCount = newerCount,
        config = config,
        skin = skin,
        macroEvaluator = macroEvaluator,
        consumer = consumer,
        foregroundToken = streamForeground.value,
        initialBaseline = recovery?.targetTail,
    )
    if (!docSnap.ready) {
        RunTimelineLoading(messages, config, modifier, innerPadding, contentTopInset)
        return
    }

    val flowRuns = LocalFlowRuns.current.value
    val flowsByMessage = remember(flowRuns, docSnap.messages) { flowRunsByMessage(flowRuns, docSnap.messages) }
    val items = remember(docSnap.messages, versions, docSnap.liveMessageId, flowsByMessage) {
        projectConversationItems(
            messages = docSnap.messages,
            versions = versions,
            liveMessageId = docSnap.liveMessageId,
            flowsByMessage = flowsByMessage,
        )
    }
    val rawById = remember(docSnap.rawMessages) { docSnap.rawMessages.associateBy { it.id } }

    val stored = remember(sid, departure) {
        if (departure == null) savedScroll?.get(sid) else departure.resolve(docSnap.rawMessages)
    }
    val density = LocalDensity.current
    val scroll = remember(consumer) {
        val savedIdx = itemIndexForSaved(stored, items)
        val initial = initialMessageListPosition(items.size, savedIdx, stored?.offset ?: 0, true)
        val list = LazyListState(initial.index, initial.offset)
        val touch = ListTouchFlag()
        val follow = FollowState(with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() }).also {
            if (stored?.anchorId?.isNotEmpty() == true) {
                if (departure != null) it.restoreRead(departure.following) else it.holdRead("history")
            }
        }
        MessageScrollController(list, follow, touch)
    }
    val scope = rememberCoroutineScope()
    val placement = remember(scroll, scope) { RunTailPlacement(scroll, scope) }
    val seenItemKeys = remember(consumer) { HashSet<String>() }
    val seededInitial = remember(consumer) { booleanArrayOf(false) }
    val collapseState = rememberRunCollapseState(sid)
    val interaction = remember(consumer) { MessageInteractionState() }
    KeepInlineSelectionOnCurrentMessage(interaction, docSnap.messages, docSnap.selectionBodies)
    LaunchedEffect(interaction.active) {
        if (interaction.active is MessageInteraction.Selecting) scroll.read()
    }

    RunTimelineEffects(
        scroll = scroll,
        sessionId = sid,
        items = items,
        rawMessages = docSnap.rawMessages,
        savedScroll = savedScroll,
        hasNewer = newerCount > 0,
        bottomPaddingPx = with(density) { bottomAnchorPadding(innerPadding).toPx() },
        sentMessageId = sentMessageId,
    )

    val lastMsg = docSnap.messages.lastOrNull { it.parts.isNotEmpty() }
    val suppressWaiting = lastMsg?.role == ChatRole.User && lastMsg.source != MessageSource.USER
    val runningFlow = flowsByMessage.values.any { it.status == FlowExecutionStatus.RUNNING }
    val awaiting = !suppressWaiting && (!runningFlow || retrying != null) &&
        (awaitingFirstToken || awaitingRound || flowNode != null) && newerCount == 0
    val retryText = retrying?.let { retryLabel(it.attempt, it.maxAttempts, it.reason) }

    val tts = LocalTtsPlayback.current
    val ttsState = tts?.state?.collectAsStateWithLifecycle()?.value
    val paging = rememberRunTimelinePaging(scroll, items, hasOlder, newerCount > 0, onLoadPage, onWarmPages)
    val inputModifier = rememberMessageScrollInputModifier(scroll.input)
    val anchor = remember(scroll) {
        ListAnchor(scroll::read, scroll::beginExpansion, scroll::interact) { scroll.canFollow }
    }
    val latex = rememberLatexInlineMeasurer()
    val topPadding = innerPadding.calculateTopPadding()

    // 新追加尾项首帧零高落位资格（仅前台持续观察期的新尾项，冷启/切会话/Home 恢复一律直出）
    val currentEpoch = streamForeground.value
    val enteringTailKey = if (seededInitial[0] && newerCount == 0 && currentEpoch != null && !scroll.recoveringHome) {
        items.lastOrNull()?.itemKey?.takeIf { it !in seenItemKeys }
    } else null
    SideEffect {
        seededInitial[0] = true
        for (item in items) seenItemKeys += item.itemKey
    }

    CompositionLocalProvider(
        LocalMessageInteraction provides interaction,
        LocalListAnchor provides anchor,
        LocalMessageScrollInput provides scroll.input,
        LocalStreamForeground provides streamForeground,
        LocalLatexMeasurer provides latex,
        LocalMessageSurfaceVisible provides config.messageBubble,
    ) {
        Box(modifier.fillMaxSize()) {
            NativeMessageSelection(interaction) {
                LazyColumn(
                    state = scroll.list,
                    userScrollEnabled = false,
                    overscrollEffect = null,
                    contentPadding = PaddingValues(
                        start = Dimens.spacingL,
                        end = Dimens.spacingL,
                        top = Dimens.spacingL + contentTopInset,
                        bottom = bottomAnchorPadding(innerPadding),
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(paging)
                        .then(inputModifier)
                        .padding(top = topPadding),
                ) {
                    itemsIndexed(
                        items = items,
                        key = { _, it -> it.itemKey },
                        contentType = { _, item ->
                            when (item) {
                                is ConversationItem.UserTurn -> "user"
                                is ConversationItem.AgentRun -> "run"
                                is ConversationItem.SummaryDivider -> "summary"
                            }
                        },
                    ) { index, item ->
                        // 项间距挂在非首项顶部：尾部追加新气泡绝不改写上一条旧气泡的高度
                        val itemGap = if (index > 0) Modifier.padding(top = Dimens.spacingM) else Modifier
                        val entryScope = if (item.itemKey == enteringTailKey && currentEpoch != null) {
                            remember(item.itemKey, placement, streamForeground, currentEpoch) {
                                RunStreamEntryScope(placement, item.itemKey, streamForeground, currentEpoch) { key ->
                                    key == item.itemKey || key == "timeline-waiting"
                                }
                            }
                        } else null
                        val itemModifier = itemGap.runStreamBlockEntry(entryScope)
                        when (item) {
                            is ConversationItem.UserTurn -> UserBubble(
                                turn = item,
                                rawMessage = rawById[item.message.id] ?: item.message,
                                sessionId = sid,
                                documents = docSnap.documents,
                                canonicalSelection = docSnap.canonicalSelection,
                                selectionBody = docSnap.selectionBodies[item.message.id],
                                config = config,
                                actions = actions,
                                readOnly = readOnly,
                                modifier = itemModifier,
                            )
                            is ConversationItem.AgentRun -> {
                                val primaryId = item.primaryAssistant?.id
                                val isStreaming = item.isLive ||
                                    (docSnap.hasStreamingBacklog && docSnap.liveMessageId != null && docSnap.liveMessageId in item.messageIds)
                                val ttsPhase = if (primaryId != null && tts != null) {
                                    if (ttsState?.activeMessageId == primaryId) ttsState.phase else TtsPlaybackPhase.Idle
                                } else null
                                val onListen: ((String) -> Unit)? = if (primaryId != null && tts != null) {
                                    { text -> tts.toggle(primaryId, text) }
                                } else null
                                RunBubble(
                                    run = item,
                                    sessionId = sid,
                                    rawMessages = rawById,
                                    documents = docSnap.documents,
                                    liveReleasedTexts = docSnap.liveReleasedTexts,
                                    canonicalSelection = docSnap.canonicalSelection,
                                    selectionBodies = docSnap.selectionBodies,
                                    collapseState = collapseState,
                                    config = config,
                                    actions = actions,
                                    streaming = isStreaming,
                                    readOnly = readOnly,
                                    ttsPhase = ttsPhase,
                                    onListen = onListen,
                                    onRunPlaced = docSnap.onRunPlaced,
                                    modifier = itemModifier,
                                )
                            }
                            is ConversationItem.SummaryDivider -> SummaryDividerItem(
                                item = item,
                                config = config,
                                readOnly = readOnly,
                                actions = actions,
                                modifier = itemModifier,
                            )
                        }
                    }
                    if (awaiting) {
                        item(key = "timeline-waiting") {
                            InlineNonBodyContent { TailGeneratingIndicator(true, flowNode, retryText) }
                        }
                    }
                }
            }
            InlineSelectionLifecycle(interaction, scroll.list)
            LoadOlderChip(
                visible = loadingOlder && !scroll.list.canScrollBackward,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = topPadding + contentTopInset),
            )
            JumpToBottomFab(
                visible = newerCount > 0 || (!scroll.follow.isFollowing || scroll.awaitingExpansion) && scroll.list.canScrollForward,
                onClick = {
                    scroll.requestBottom()
                    if (newerCount > 0) onJumpToLatest()
                },
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = Dimens.spacingL, bottom = innerPadding.calculateBottomPadding() + Dimens.spacingL),
            )
        }
    }
}
