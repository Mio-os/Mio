package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.component.DepartureRead
import com.mine.mio.feature.chat.component.LocalHomeChatWindow
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.SourceStamp
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.presentation.ChatRow
import com.mine.mio.feature.chat.message.presentation.PagePresentation
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import com.mine.mio.feature.chat.message.presentation.ResumeTarget
import com.mine.mio.feature.chat.message.presentation.RowKey
import com.mine.mio.feature.chat.message.presentation.RowPayload
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.yield
import kotlin.math.abs

private data class ReadGoal(val index: Int, val row: ChatRow, val inner: Int, val padding: Int, val minimum: ChatDocument?) {
    val placement: ReadPlacement get() = ReadPlacement(index, row.key, inner, padding, minimum?.stamp, minimum?.options)
}
private data class ReadPlacement(val index: Int, val key: RowKey, val inner: Int, val padding: Int,
    val source: SourceStamp?, val options: DisplayOptions?)

@Composable
internal fun MessageTimelineEffects(
    state: MessageTimelineState, sessionId: String, rows: List<ChatRow>, presentation: PagePresentation,
    savedScroll: SavedScrollStore?, hasNewer: Boolean, padding: Float, sentMessageId: String?,
) {
    val foreground = LocalNavForeground.current
    val latestRows by rememberUpdatedState(rows)
    val latestPresentation by rememberUpdatedState(presentation)
    val home = LocalHomeChatWindow.current
    SideEffect {
        state.rows = rows
        state.scroll.foreground = foreground
        state.scroll.hasNewer = hasNewer
        state.scroll.rowsPending = state.restoring
        state.scroll.bottomPadding = padding
        state.seedInitialCheckpoint(presentation)
        state.resolveMissingAnchor(presentation.fullMessages)
        state.readRequest?.takeIf { checkpointIncompatible(it, presentation) }?.let { state.cancelRestore() }
    }
    if (home != null) DisposableEffect(home, state, sessionId) {
        val capture: (String) -> DepartureRead? = { id ->
            if (id != sessionId) null else state.captureRead()?.let { saved ->
                val source = latestPresentation.rawMessages.firstOrNull { it.id == saved.anchorId }
                val key = saved.readAnchor?.let { resolveReadRow(it, state.rows) }?.let { state.rows[it].key.toString() }
                val item = state.list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
                source?.let { DepartureRead(saved, state.follow.isFollowing, item?.key?.toString() ?: saved.anchorId,
                    saved.offset, it) }
            }
        }
        home.onDeparture = capture
        onDispose { if (home.onDeparture === capture) home.onDeparture = null }
    }
    if (savedScroll != null) LaunchedEffect(state, sessionId, savedScroll) {
        snapshotFlow {
            state.positions.revision
            if (state.restoring) null
            else if (!state.scroll.hasNewer && state.list.layoutInfo.isAtBottom(state.scroll.bottomPadding)) SavedScroll.Bottom
            else state.captureRead()
        }.filterNotNull().collect { savedScroll[sessionId] = it }
    }
    val request = state.readRequest
    LaunchedEffect(state, request) {
        if (request == null) return@LaunchedEffect
        val current = { state.readRequest === request }
        val first = snapshotFlow {
            if (!fixedCheckpointCovered(request, latestPresentation, sessionId)) null else
                timelineSavedIndex(request.saved, latestRows)?.let { latestRows[it] }
        }.filterNotNull().first()
        val anchor = state.anchorFor(request, first)
        val minimums = latestPresentation.timeline.documents.toMutableMap()
        val minimumPayloads = latestRows.associate { it.key to it.payloadRevision }.toMutableMap()
        var target: ResumeTarget? = null
        var required: Map<RowKey, Long> = emptyMap()
        var applied: ReadPlacement? = null
        var needsLayout = true
        while (current()) {
            val located = snapshotFlow {
                if (!fixedCheckpointCovered(request, latestPresentation, sessionId)) null else
                    resolveReadRow(anchor, latestRows)?.let { it to latestRows[it] }
            }.filterNotNull().first()
            if (!current()) break
            val visible = state.list.layoutInfo.visibleItemsInfo.any { it.key == located.second.key.toString() }
            if (!visible) {
                if (!restoreWhenPermitted(state, current) {
                    resolveReadRow(anchor, latestRows)?.let { it to 0 }
                }) break
                snapshotFlow {
                    val index = resolveReadRow(anchor, latestRows)
                    val key = index?.let { latestRows[it].key }
                    !current() || key != located.second.key || state.list.layoutInfo.visibleItemsInfo.any { it.key == key.toString() && it.size > 0 }
                }.first { it }
                applied = null
                continue
            }
            val measured = snapshotFlow {
                val index = resolveReadRow(anchor, latestRows)
                val row = index?.let { latestRows[it] }
                val visibleNow = row != null && state.list.layoutInfo.visibleItemsInfo.any { it.key == row.key.toString() }
                Triple(row?.key, visibleNow, readGoal(state, anchor, latestRows, minimums))
            }.first { !current() || it.first != located.second.key || !it.second || it.third != null }
            if (!current()) break
            if (measured.first != located.second.key || !measured.second) { applied = null; continue }
            val goal = measured.third ?: continue
            if (applied != goal.placement) {
                val y = state.positions.viewportOffsetFor(anchor, goal.row, goal.minimum)
                if (y == null || abs(y - anchor.viewportOffsetPx) > 1) {
                    if (!restoreWhenPermitted(state, current) {
                        val index = resolveReadRow(anchor, latestRows) ?: return@restoreWhenPermitted null
                        val row = latestRows[index]
                        if (state.list.layoutInfo.visibleItemsInfo.none { it.key == row.key.toString() }) index to 0
                        else readGoal(state, anchor, latestRows, minimums)?.let { it.index to it.padding + it.inner - anchor.viewportOffsetPx }
                    }) break
                }
                applied = goal.placement
                needsLayout = true
                continue
            }
            val requirements = requiredPageRows(state, request, goal, latestRows, minimumPayloads)
            if (requirements == null) {
                snapshotFlow {
                    val now = readGoal(state, anchor, latestRows, minimums)
                    now?.placement != applied || now != null && requiredPageRows(state, request, now, latestRows, minimumPayloads) != null
                }.first { !current() || it }
                continue
            }
            if (target == null) {
                state.receipt = null
                val document = goal.minimum
                target = state.bridge.beginRecovery(goal.row.key.messageId, document?.stamp?.chainEpoch ?: 1L,
                    document?.stamp?.revision ?: requirements.getValue(goal.row.key),
                    request.checkpointSources?.entries?.firstOrNull { it.key.messageId == goal.row.key.messageId && it.key.partKey == goal.row.key.partKey }?.value?.length
                        ?: goal.row.s1Span.end,
                    anchor, request.homeFollower, requirements)
                required = requirements
            } else if (needsLayout || required != requirements) {
                state.receipt = null
                state.bridge.remapRequiredRows(target.recoveryToken, requirements)
                required = requirements
            }
            needsLayout = false
            val token = target.recoveryToken
            val signal = snapshotFlow {
                val now = readGoal(state, anchor, latestRows, minimums)
                val rowsReady = now?.let { requiredPageRows(state, request, it, latestRows, minimumPayloads) }
                val geometry = now?.placement?.takeIf { rowsReady == required }
                val receipt = state.receipt?.takeIf { it.recoveryToken == token && required.keys.all(it.requiredRows::contains) }
                geometry to receipt
            }.first { !current() || it.first != applied || it.second != null }
            if (!current()) break
            val confirmed = signal.second
            if (signal.first == applied && confirmed != null && fixedCheckpointCovered(request, latestPresentation, sessionId)) {
                // The receipt already proves these sources actually placed. Releasing a
                // cursor must not wait for another unchanged-size layout after recovery.
                for (key in confirmed.requiredRows) {
                    val id = DocumentId(sessionId, key.messageId, key.partKey)
                    if (id in latestPresentation.timeline.documents) latestPresentation.textStates[id]?.markPlaced()
                }
                state.complete(request)
                break
            }
        }
    }
    var handled by rememberSaveable(sessionId) { mutableStateOf<String?>(null) }
    if (sentMessageId != null && sentMessageId != handled && foreground && rows.any { it.key.messageId == sentMessageId }) {
        LaunchedEffect(state, sentMessageId) { state.scroll.requestBottom(); handled = sentMessageId }
    }
    MessageFollowEffect(state.scroll, 0)
}

private fun readGoal(state: MessageTimelineState, anchor: ReadAnchor, rows: List<ChatRow>, minimums: MutableMap<DocumentId, ChatDocument>): ReadGoal? {
    state.positions.revision
    val index = resolveReadRow(anchor, rows) ?: return null
    val row = rows[index]
    if (!state.rowReady(row) || state.positions.rowHeight(row.key)?.let { it <= 0 } != false) return null
    if (state.list.layoutInfo.visibleItemsInfo.none { it.key == row.key.toString() }) return null
    val doc = (row.payload as? RowPayload.DocumentBlockPayload)?.document
    val minimum = doc?.let { current -> minimums[current.id]?.takeIf {
        it.stamp.chainEpoch == current.stamp.chainEpoch && it.options == current.options
    } ?: current.also { minimums[current.id] = it } }
    return state.positions.offsetFor(anchor, row, minimum)?.let { ReadGoal(index, row, it, state.list.layoutInfo.beforeContentPadding, minimum) }
}

private fun requiredPageRows(state: MessageTimelineState, request: TimelineReadRequest, goal: ReadGoal,
    rows: List<ChatRow>, minimums: MutableMap<RowKey, Long>): Map<RowKey, Long>? {
    val required = linkedMapOf(goal.row.key to minimums.getOrPut(goal.row.key) { goal.row.payloadRevision })
    if (request.homeFollower && state.list.layoutInfo.lastItemOverhangPx(state.scroll.bottomPadding)?.isFinite() == true) {
        val byKey = rows.associateBy { it.key.toString() }
        for (item in state.list.layoutInfo.visibleItemsInfo) {
            if (item.size <= 0) continue
            val row = byKey[item.key] ?: continue
            if (!state.rowReady(row)) return null
            required[row.key] = minimums.getOrPut(row.key) { row.payloadRevision }
        }
    }
    return required
}

private suspend fun restoreWhenPermitted(
    state: MessageTimelineState, current: () -> Boolean, resolve: () -> Pair<Int, Int>?,
): Boolean {
    while (current()) {
        val choice = snapshotFlow {
            state.positions.revision
            if (!current()) null else if (state.scroll.foreground && !state.touch.touching &&
                !state.scroll.userScrolling && !state.list.isScrollInProgress) resolve() else null
        }.filterNotNull().first()
        if (!current()) return false
        if (state.scroll.restoreAnchor(choice.first, choice.second) { current() && resolve() == choice }) return true
        yield()
    }
    return false
}

private fun fixedCheckpointCovered(request: TimelineReadRequest, presentation: PagePresentation, sessionId: String): Boolean {
    val target = request.checkpoint ?: return true
    if (target.isEmpty()) return false // Initial baseline has not arrived yet.
    val actual = presentation.timeline.messages.associateBy { it.id }
    if (target.any { before -> actual[before.id]?.let { isMessageSourceContinuation(before, it) } != true }) return false
    val sources = request.checkpointSources.orEmpty().ifEmpty {
        buildMap {
            for (message in target) for ((key, part) in PartKeyMapper.map(message.parts)) {
                val text = when (part) {
                    is ChatMessagePart.Text -> part.content.takeUnless { key is PartKey.TransientBlank }
                    is ChatMessagePart.Summary -> part.content
                    is ChatMessagePart.Thinking -> part.content
                    else -> null
                }
                if (text != null) put(DocumentId(sessionId, message.id, key), text)
            }
        }
    }
    return sources.all { (id, text) ->
        val document = presentation.timeline.documents[id] ?: return@all false
        if (!document.s1Source.startsWith(text)) return@all false
        // The same captured text may still require its canonical terminal compilation. A later
        // append does not move this checkpoint or make us wait for the entire future stream.
        val source = presentation.textStates[id]?.current
        source == null || source.releasedText != text || document.stamp.completionMode == source.payloadStamp.completionMode
    }
}

private fun checkpointIncompatible(request: TimelineReadRequest, presentation: PagePresentation): Boolean {
    val actual = presentation.timeline.messages.associateBy { it.id }
    return request.checkpoint?.any { before -> actual[before.id]?.let { after ->
        !isMessageSourceContinuation(before, after) && !isMessageSourceContinuation(after, before)
    } == true } == true
}
