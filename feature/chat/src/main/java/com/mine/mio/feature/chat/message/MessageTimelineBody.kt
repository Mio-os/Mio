package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.audio.TtsPlaybackController
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.audio.TtsPlaybackState
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.FlowExecution
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.parts.LocalExpansionReadiness
import com.mine.mio.feature.chat.message.parts.LocalProcessStepExpansion
import com.mine.mio.feature.chat.message.presentation.*

@Composable
internal fun MessageTimelineBody(
    state: MessageTimelineState, presentation: PagePresentation, rows: List<ChatRow>, sessionId: String,
    selection: TimelineSelectionDocuments, interaction: MessageInteractionState, processes: TimelineProcessState,
    config: MessageDisplayConfig, actions: FlatMessageActions, versions: Map<String, List<String>>, generating: Boolean,
    innerPadding: PaddingValues, contentTopInset: Dp, readOnly: Boolean, hasOlder: Boolean, hasNewer: Boolean,
    loadingOlder: Boolean, onLoad: (Boolean) -> Unit, onWarm: (Boolean) -> Unit, onBottom: () -> Unit,
    awaiting: Boolean, awaitingNode: String?, awaitingRetry: String?, flows: Map<String, FlowExecution>,
    tts: TtsPlaybackController?, ttsState: TtsPlaybackState?, modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val foreground = presentation.foreground ?: rememberStreamForeground()
    val placement = remember(state.scroll, scope) { StreamTailPlacement(state.scroll, scope) }
    val anchor = remember(state.scroll) {
        ListAnchor(state.scroll::read, state.scroll::beginExpansion, state.scroll::interact) { state.scroll.canFollow }
    }
    val paging = rememberTimelinePaging(state, rows, presentation.timeline.messages.map { it.id }, hasOlder, hasNewer, onLoad, onWarm)
    val input = rememberMessageScrollInputModifier(state.scroll.input)
    val rowMessages = remember(rows, awaiting) {
        rows.associate { it.key.toString() to it.key.messageId } +
            if (awaiting) mapOf("timeline-waiting" to rows.lastOrNull()?.key?.messageId.orEmpty()) else emptyMap()
    }
    val messages = remember(presentation.timeline.messages) { presentation.timeline.messages.associateBy { it.id } }
    val rawMessages = remember(presentation.rawMessages) { presentation.rawMessages.associateBy { it.id } }
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val latex = com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer()
    val deliveries = remember(state.consumer) { LinkedHashMap<Pair<RowKey, Long>, RowResourceDelivery>() }
    val rowReady: (ChatRow) -> Boolean = { row ->
        val owner = presentation.timeline.structure.processOwners[row.key]
        val header = (row.payload as? RowPayload.ChromePayload)?.tag?.startsWith("process:") == true
        val settled = owner == null || header || processes.faces[owner]?.let { it.expanded && it.progress == 1f } == true
        settled && deliveries[row.key to row.payloadRevision]?.ready == true
    }
    SideEffect {
        val active = rows.mapTo(HashSet()) { it.key to it.payloadRevision }
        deliveries.keys.retainAll(active)
        state.rowReady = rowReady
    }
    CompositionLocalProvider(LocalMessageInteraction provides interaction, LocalListAnchor provides anchor,
        LocalDocumentReadPositions provides state.positions, LocalDocumentReadAnchor provides state.readRequest?.saved?.readAnchor,
        LocalStreamForeground provides foreground, LocalStreamTailPlacement provides placement,
        LocalMessageScrollInput provides state.scroll.input,
        com.mine.mio.core.renderengine.latex.LocalLatexMeasurer provides latex,
        com.mine.mio.feature.chat.message.parts.LocalMessageSurfaceVisible provides config.messageBubble) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val metrics = Triple(maxWidth, density.fontScale, density.density)
            val previousMetrics = remember(state) { arrayOfNulls<Any>(1) }
            val beforeResize = if (previousMetrics[0] != null && previousMetrics[0] != metrics) state.captureRead() else null
            SideEffect { previousMetrics[0] = metrics; if (beforeResize != null) state.preserveRead(beforeResize) }
            TimelineSurfaceLayer(rows, state.list, state.surfaces, config, Modifier.fillMaxSize()) {
                NativeMessageSelection(interaction) {
                    LazyColumn(state = state.list, userScrollEnabled = false, overscrollEffect = null,
                        modifier = Modifier.fillMaxSize().nestedScroll(paging).then(input)
                            .padding(top = innerPadding.calculateTopPadding())
                            .onPlaced { state.positions.viewport = it }
                            .chatPageLayout(state.bridge, visibleKeys = {
                                state.list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key.toString() }
                            }) { state.receipt = it },
                        contentPadding = PaddingValues(start = Dimens.spacingL, end = Dimens.spacingL,
                            top = Dimens.spacingL + contentTopInset, bottom = bottomAnchorPadding(innerPadding))) {
                        items(rows, key = { it.key.toString() }, contentType = { it.contentType }) { row ->
                            val message = messages[row.key.messageId] ?: return@items
                            val rawMessage = rawMessages[message.id] ?: message
                            val partIndex = presentation.timeline.partKeys[message.id]?.indexOf(row.key.partKey) ?: -1
                            val docId = DocumentId(sessionId, message.id, row.key.partKey)
                            val textState = presentation.textStates[docId]
                            val sourceDelivered = docId in presentation.timeline.documents && row.payload !is RowPayload.ChromePayload
                            val delivery = deliveries.getOrPut(row.key to row.payloadRevision) { RowResourceDelivery() }
                            val process = presentation.timeline.structure.processOwners[row.key]
                            val face = processes.faces[process]
                            val streaming = generating && message.id == presentation.liveMessageId ||
                                presentation.timeline.pendingDocuments.any { it.messageId == message.id } ||
                                presentation.textStates.any { it.key.messageId == message.id && it.value.current.hasBacklog }
                            val entryEpoch = foreground.value
                            val enters = remember(row.key, entryEpoch) {
                                !state.wasPresented(row.key) && presentation.isNewLiveRow(row)
                            }
                            val entry = entryEpoch?.takeIf { enters }?.let { epoch ->
                                remember(row.key, foreground, epoch) {
                                    StreamEntryScope(placement, row.key.toString(), foreground, epoch) { key -> rowMessages[key] == message.id }
                                }
                            }
                            DisposableEffect(row.key, state.positions) { onDispose { state.positions.removeRow(row.key) } }
                            val selected = (interaction.active as? MessageInteraction.Selecting)?.takeIf { it.message.id == message.id }
                            val readonlyPress = if (readOnly && selected == null && !streaming && selection.bodies[message.id]?.canSelect == true)
                                messageLongPress { at, point ->
                                    interaction.open(row.key.toString(), at, point)
                                    (interaction.active as? MessageInteraction.Menu)?.let { interaction.select(it, message, selection.bodies.getValue(message.id)) }
                                } else Modifier
                            Box(Modifier.fillMaxWidth().chatRowPlacement(row, state.bridge, { rowReady(row) }) { state.positions.viewport }
                                .onPlaced { coordinates ->
                                    state.positions.placeRow(row, coordinates)
                                    if (coordinates.size.height > 0) state.markPresented(row.key)
                                    if (!state.restoring && sourceDelivered && rowReady(row)) textState?.markPlaced()
                                }.onGloballyPositioned {
                                    selected?.takeIf { it.menu.rowKey == row.key.toString() }?.start?.placed = true
                                    if (!state.restoring && sourceDelivered && rowReady(row)) textState?.markPlaced()
                                }, contentAlignment = if (message.role == ChatRole.User) Alignment.TopEnd else Alignment.TopStart) {
                                holder.SaveableStateProvider(row.key.toString()) {
                                    CompositionLocalProvider(LocalDocumentReadRowKey provides row.key,
                                        LocalCanonicalSelectionDocument provides selection.canonical[docId],
                                        LocalTextPresentation provides textState?.current,
                                        LocalStreamBlockEntry provides entry,
                                        LocalRowResourceDelivery provides delivery,
                                        LocalProcessStepExpansion provides processes.step(row.key.toString()),
                                        LocalExpansionReadiness provides listOfNotNull(face?.readiness)) {
                                        val child: @Composable () -> Unit = {
                                            ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
                                                FlatMessageRow(row, rawMessage, message.parts, config, streaming, versions[message.id], actions,
                                                    modifier = Modifier.timelineSurfaceRow(row, state.surfaces).then(readonlyPress)
                                                        .then(if (process != null && row.contentType != RowContentType.HEADER) Modifier.processReveal(face?.progress ?: 0f) else Modifier),
                                                    surging = streaming && config.avatarSurge,
                                                    ttsPhase = if (message.role == ChatRole.Assistant && tts != null)
                                                        if (ttsState?.activeMessageId == message.id) ttsState.phase else TtsPlaybackPhase.Idle else null,
                                                    onListen = tts?.let { { text -> it.toggle(message.id, text) } }, flowRun = flows[message.id],
                                                    processSteps = process?.let(presentation.timeline.structure.processSteps::get).orEmpty(),
                                                    processExpanded = face?.expanded == true,
                                                    onProcessToggle = { if (process != null) processes.toggle(process, state.scroll) },
                                                    selectionBody = selection.bodies[message.id], readOnly = readOnly, partIndex = partIndex)
                                            }
                                        }
                                        if (readOnly) InlineSelectionBody(selected, row.key.toString(), child) else child()
                                    }
                                }
                            }
                        }
                        if (awaiting) item(key = "timeline-waiting") { InlineNonBodyContent { TailGeneratingIndicator(true, awaitingNode, awaitingRetry) } }
                    }
                }
            }
            InlineSelectionLifecycle(interaction, state.list)
            LoadOlderChip(loadingOlder && !state.list.canScrollBackward,
                Modifier.align(Alignment.TopCenter).padding(top = innerPadding.calculateTopPadding() + contentTopInset))
            JumpToBottomFab(visible = hasNewer || (!state.follow.isFollowing || state.scroll.awaitingExpansion) && state.list.canScrollForward,
                onClick = onBottom, modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = Dimens.spacingL, bottom = innerPadding.calculateBottomPadding() + Dimens.spacingL))
        }
    }
}
