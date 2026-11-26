package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.FlowExecutionStatus
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.feature.chat.component.LocalDepartureRead
import com.mine.mio.feature.chat.component.LocalFlowRuns
import com.mine.mio.feature.chat.component.flowRunsByMessage
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.presentation.ConsumerKey
import com.mine.mio.feature.chat.message.presentation.RowPayload
import com.mine.mio.feature.chat.message.presentation.rememberTimelineProjection
import com.mine.mio.feature.chat.voice.LocalTtsPlayback
import java.util.concurrent.atomic.AtomicLong

private val TimelineConsumerIds = AtomicLong()

@Composable
internal fun MessageTimelinePage(
    messages: List<ChatMessage>, generating: Boolean, awaitingFirstToken: Boolean, awaitingRound: Boolean,
    flowNode: String?, retrying: AgentRetry?, hasOlder: Boolean, newerCount: Int, loadingOlder: Boolean,
    onLoadPage: (Boolean) -> Unit, onWarmPages: (Boolean) -> Unit, onJumpToLatest: () -> Unit,
    versions: Map<String, List<String>>, skin: DisplaySkinHandle?, macroEvaluator: DisplayMacroEvaluator?,
    actions: FlatMessageActions, modifier: Modifier, innerPadding: PaddingValues, config: MessageDisplayConfig,
    sessionId: String?, savedScroll: SavedScrollStore?, contentTopInset: Dp, readOnly: Boolean, sentMessageId: String?,
    onState: (MessageTimelineState, TimelineProcessState) -> Unit = { _, _ -> },
) {
    val sid = sessionId.orEmpty()
    val consumer = remember(sid) { ConsumerKey("timeline:$sid:${TimelineConsumerIds.incrementAndGet()}", 1L) }
    val departure = LocalDepartureRead.current
    val recovery = LocalHomeTextRecovery.current
    val stored = remember(sid, departure) { if (departure == null) savedScroll?.get(sid) else departure.resolve(messages) }
    var mounted by remember(consumer) { mutableStateOf<MessageTimelineState?>(null) }
    val following = mounted?.let { it.follow.isFollowing || it.restoring && departure?.following == true }
        ?: (departure?.following ?: (stored?.anchorId.isNullOrEmpty()))
    val visibleSources by remember(mounted, sid) { derivedStateOf<Set<DocumentId>> {
        val state = mounted
        if (state == null) emptySet() else {
            val rows = state.rows.associateBy { it.key.toString() }
            state.list.layoutInfo.visibleItemsInfo.mapNotNullTo(HashSet<DocumentId>()) { item ->
                rows[item.key]?.let { DocumentId(sid, it.key.messageId, it.key.partKey) }
            }
        }
    } }
    val baseline = remember(recovery) { listOfNotNull(recovery?.targetTail) }
    val projection = rememberTimelineProjection(messages, generating, sid, newerCount, config, skin, macroEvaluator,
        consumer, baseline, following, visibleSources, beforeCommit = { mounted?.beforeSemanticCommit() })
    val timeline = projection.timeline
    if (timeline.rows.isEmpty() && !timeline.initialReady) {
        TimelineLoading(messages, config, modifier, innerPadding, contentTopInset)
        return
    }
    val density = LocalDensity.current
    val width = LocalConfiguration.current.screenWidthDp
    val saved = stored?.let { adaptLegacyReadPosition(it, timeline, projection.rawMessages, sid,
        width, density, with(density) { (Dimens.spacingL + contentTopInset).roundToPx() }) }
    if (stored != null && saved == null) {
        TimelineLoading(messages, config, modifier, innerPadding, contentTopInset)
        return
    }
    val savedIndex = saved?.readAnchor?.let { resolveReadRow(it, timeline.rows) }
    val restoredRow = savedIndex?.let(timeline.rows::get)
    val group = restoredRow?.key?.let(timeline.structure.processOwners::get)
    val header = (restoredRow?.payload as? RowPayload.ChromePayload)?.tag?.startsWith("process:") == true
    val requiredGroups = if (group != null && (!header || saved?.readAnchor?.expanded == true)) setOf(group) else emptySet()
    val requiredSteps = if (!header && saved?.readAnchor?.expanded == true && restoredRow != null) setOf(restoredRow.key.toString()) else emptySet()
    val processes = rememberTimelineProcesses(sid, requiredGroups, requiredSteps)
    val state = remember(consumer) { MessageTimelineState(consumer,
        timelineVisibleRows(timeline, processes, false, config = config, readOnly = readOnly),
        saved, departure, with(density) { FollowBandDp.toPx() }, with(density) { AttachBandDp.toPx() },
        projection.baselineMessages, projection.baselineSources) }
    SideEffect { mounted = state; onState(state, processes) }
    processes.bind(timeline.structure.processSteps.keys, state.scroll)
    val runs = LocalFlowRuns.current.value
    val flows = remember(runs, timeline.messages) { flowRunsByMessage(runs, timeline.messages) }
    val rows = timelineVisibleRows(timeline, processes, flowMessages = flows.keys, config = config, readOnly = readOnly)
    val selection = remember(timeline, config.markdownEnabled, config.latexEnabled, config.htmlEnabled) {
        timelineSelectionDocuments(timeline, sid, config)
    }
    val interaction = remember(consumer) { MessageInteractionState() }
    KeepInlineSelectionOnCurrentMessage(interaction, timeline.messages, selection.bodies)
    androidx.compose.runtime.LaunchedEffect(interaction.active) { if (interaction.active is MessageInteraction.Selecting) state.scroll.read() }
    SideEffect {
        state.bridge.onPresentationPublished(timeline.revision)
        state.decorateRead = { position ->
            val anchor = position.readAnchor
            val index = anchor?.let { resolveReadRow(it, state.rows) }
            val row = index?.let(state.rows::get)
            val owner = row?.let { timeline.structure.processOwners[it.key] }
            val expanded = when {
                row?.payload is RowPayload.ChromePayload && owner != null -> owner in processes.expanded
                row?.payload is RowPayload.PartPayload && (row.payload.part is ChatMessagePart.Tool || row.payload.part is ChatMessagePart.Thinking) -> processes.step(row.key.toString()).value
                else -> null
            }
            if (anchor == null) position else position.copy(readAnchor = anchor.copy(expanded = expanded))
        }
    }
    MessageTimelineEffects(state, sid, rows, projection, savedScroll, newerCount > 0,
        with(density) { bottomAnchorPadding(innerPadding).toPx() }, sentMessageId)
    val last = timeline.messages.lastOrNull { it.parts.isNotEmpty() }
    val suppress = last?.role == ChatRole.User && last.source != MessageSource.USER
    val runningFlow = flows.values.any { it.status == FlowExecutionStatus.RUNNING }
    val awaiting = !suppress && (!runningFlow || retrying != null) &&
        (awaitingFirstToken || awaitingRound || flowNode != null) && newerCount == 0
    val tts = LocalTtsPlayback.current
    val ttsState = tts?.state?.collectAsStateWithLifecycle()?.value
    MessageTimelineBody(state, projection, rows, sid, selection, interaction, processes, config, actions, versions, generating,
        innerPadding, contentTopInset, readOnly, hasOlder, newerCount > 0, loadingOlder, onLoadPage, onWarmPages,
        onBottom = { state.scroll.requestBottom(); if (newerCount > 0) onJumpToLatest() },
        awaiting, flowNode, retrying?.let { retryLabel(it.attempt, it.maxAttempts, it.reason) }, flows, tts, ttsState, modifier)
}

@Composable
private fun TimelineLoading(messages: List<ChatMessage>, config: MessageDisplayConfig, modifier: Modifier,
    padding: PaddingValues, top: Dp) {
    Box(modifier.fillMaxSize().padding(top = padding.calculateTopPadding() + top)) {
        val message = messages.lastOrNull()
        if (message != null && (message.role == ChatRole.Assistant || config.userAvatar)) {
            MessageHeader(message.role == ChatRole.User, config, message.createdAt, false, message.modelId)
        }
        if (messages.isNotEmpty()) CircularProgressIndicator(Modifier.align(Alignment.Center).height(20.dp))
    }
}
