package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.component.DepartureRead
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.presentation.ChatLayoutBridge
import com.mine.mio.feature.chat.message.presentation.ChatRow
import com.mine.mio.feature.chat.message.presentation.ConsumerKey
import com.mine.mio.feature.chat.message.presentation.LayoutReceipt
import com.mine.mio.feature.chat.message.presentation.PagePresentation
import com.mine.mio.feature.chat.message.presentation.ReadAnchor

// Null checkpoint denotes an ordinary semantic-preservation request. An initial restoration
// freezes its actual return baseline once; later input never advances that source target.
internal data class TimelineReadRequest(
    val serial: Long, val saved: SavedScroll, val homeFollower: Boolean,
    val checkpoint: List<ChatMessage>? = null,
    val checkpointSources: Map<DocumentId, String>? = null,
)

internal fun timelineSavedIndex(saved: SavedScroll?, rows: List<ChatRow>): Int? {
    saved?.readAnchor?.let { resolveReadRow(it, rows)?.let { index -> return index } }
    val messageId = saved?.anchorId?.takeIf { it.isNotEmpty() } ?: return null
    val candidates = rows.indices.filter { rows[it].key.messageId == messageId }
    // A message-only checkpoint denotes its first readable content, not optional chrome.
    // With avatars/date disabled the header is legitimately zero-height forever.
    return candidates.firstOrNull { index ->
        val row = rows[index]
        val chrome = row.payload as? com.mine.mio.feature.chat.message.presentation.RowPayload.ChromePayload
        chrome == null || chrome.tag.startsWith("process:")
    } ?: candidates.firstOrNull()

}

internal class MessageTimelineState(
    val consumer: ConsumerKey, initialRows: List<ChatRow>, saved: SavedScroll?, departure: DepartureRead?,
    detachPx: Float, attachPx: Float,
    checkpoint: List<ChatMessage> = emptyList(), checkpointSources: Map<DocumentId, String> = emptyMap(),
) {
    private val initial = initialMessageListPosition(initialRows.size, timelineSavedIndex(saved, initialRows), saved?.offset ?: 0, true)
    val list = LazyListState(initial.index, initial.offset)
    val bridge = ChatLayoutBridge(consumer)
    val positions = DocumentReadPositions()
    val surfaces = TimelineSurfaceGeometry()
    val touch = ListTouchFlag()
    val follow = FollowState(detachPx, attachPx).also {
        if (saved?.anchorId?.isNotEmpty() == true) {
            if (departure != null) it.restoreRead(departure.following) else it.holdRead("history")
        }
    }
    private var readSerial = 0L
    var readRequest by mutableStateOf(saved?.takeIf { it.anchorId.isNotEmpty() }?.let {
        TimelineReadRequest(++readSerial, it, departure?.following == true,
            checkpoint.toList().takeIf { departure != null }, checkpointSources.toMap().takeIf { departure != null })
    })
        private set
    private val presented = HashSet<com.mine.mio.feature.chat.message.presentation.RowKey>()
    fun wasPresented(key: com.mine.mio.feature.chat.message.presentation.RowKey): Boolean = key in presented
    fun markPresented(key: com.mine.mio.feature.chat.message.presentation.RowKey) { presented += key }
    var receipt by mutableStateOf<LayoutReceipt?>(null)
    var rows by mutableStateOf(initialRows)
    var decorateRead: (SavedScroll) -> SavedScroll = { it }
    var rowReady: (ChatRow) -> Boolean = { true }
    val restoring: Boolean get() = readRequest != null
    val scroll = MessageScrollController(list, follow, touch) { cancelRestore() }

    fun captureRead(): SavedScroll? = positions.capture(rows, list)?.let(decorateRead)

    fun cancelRestore() {
        val interrupted = restoring || follow.protectsHomeRead
        readRequest = null
        receipt = null
        bridge.invalidateActiveRecovery()
        if (interrupted) follow.holdRead("interrupted")
    }

    fun seedInitialCheckpoint(presentation: PagePresentation) {
        val request = readRequest ?: return
        val checkpoint = request.checkpoint ?: return
        val fixedMessages = checkpoint.ifEmpty { presentation.baselineMessages }
        val fixedSources = request.checkpointSources.orEmpty().ifEmpty { presentation.baselineSources }
        if (fixedMessages != checkpoint || fixedSources != request.checkpointSources) {
            readRequest = request.copy(checkpoint = fixedMessages.toList(), checkpointSources = fixedSources.toMap())
        }
    }

    fun resolveMissingAnchor(messages: List<ChatMessage>) {
        val request = readRequest ?: return
        if (messages.any { it.id == request.saved.anchorId }) return
        val neighbour = listOfNotNull(request.saved.previousId, request.saved.lastVisibleId)
            .firstOrNull { id -> id != request.saved.anchorId && messages.any { it.id == id } }
        if (neighbour == null) { cancelRestore(); return }
        receipt = null
        bridge.invalidateActiveRecovery()
        follow.holdRead("anchor removed")
        readRequest = TimelineReadRequest(++readSerial, SavedScroll(neighbour, 0), false)
    }

    fun preserveRead(saved: SavedScroll) {
        if (restoring || follow.isFollowing || touch.touching || scroll.userScrolling || list.isScrollInProgress) return
        readRequest = TimelineReadRequest(++readSerial, saved, false)
    }

    fun beforeSemanticCommit() {
        if (restoring || follow.isFollowing || touch.touching || scroll.userScrolling || list.isScrollInProgress) return
        captureRead()?.let(::preserveRead)
    }

    fun complete(request: TimelineReadRequest) {
        if (readRequest !== request) return
        readRequest = null
        if (request.homeFollower) {
            list.layoutInfo.lastItemOverhangPx(scroll.bottomPadding)?.let(follow::resolveReturn)
            follow.finishHomeCatchUp()
        }
    }

    fun anchorFor(request: TimelineReadRequest, row: ChatRow): ReadAnchor = request.saved.readAnchor
        ?: ReadAnchor(row.key.messageId, row.key.partKey, row.key.blockSlotId, row.s1Span,
            viewportOffsetPx = list.layoutInfo.beforeContentPadding - request.saved.offset)
}
