package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.dao.MessagePathRow
import com.mine.mio.core.domain.chat.ChainPager
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.TimelineWindow
import com.mine.mio.core.model.TimelineWindowMode
import com.mine.mio.core.model.TimelineWindowRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val RestoreBefore = 3
private const val RestoreAfter = 8

internal suspend fun readFullTimeline(
    sessionId: String,
    messages: MessageDao,
    parts: MessagePartDao,
    tx: TransactionRunner,
    blobStore: MessagePartBlobStore? = null,
): SessionTimeline {
    val (rows, partRows) = tx.run { messages.getBySession(sessionId) to parts.getBySession(sessionId) }
    if (rows.isEmpty()) return SessionTimeline(emptyList(), emptyMap())
    return withContext(Dispatchers.Default) {
        val parts = StoredMessageParts(partRows, rows.size, blobStore)
        val timeline = flattenTimeline(rows).distinctBy { it.id }
        SessionTimeline(timeline.map(parts::read), buildVersions(rows))
    }
}

internal suspend fun readTimelineWindow(
    sessionId: String,
    request: TimelineWindowRequest,
    messages: MessageDao,
    parts: MessagePartDao,
    tx: TransactionRunner,
    blobStore: MessagePartBlobStore? = null,
): TimelineWindow = withContext(Dispatchers.Default) {
    tx.run {
        // Resolve the branch from narrow rows. Payload and part-size queries are scoped to page IDs.
        val rows = messages.getPath(sessionId)
        val (selected, groups) = selectedPath(rows)
        val path = selected.distinctBy { it.id }
        val anchor = resolveAnchor(path, rows, request.anchorId).takeIf { it >= 0 }
            ?: resolveAnchor(path, rows, request.fallbackId)
        val savedEnd = request.lastId?.let { id -> path.indexOfFirst { it.id == id } } ?: -1
        val tentative = candidateRange(path.size, anchor, request, savedEnd)
        val candidates = path.subList(tentative.first, tentative.last + 1)
        val range = if (candidates.isEmpty() || request.mode == TimelineWindowMode.Refresh && anchor >= 0) {
            tentative
        } else {
            val costs = parts.getWindowSizes(candidates.map { it.id }).associate { it.messageId to it.chars }
            limitWindow(tentative, anchor, savedEnd, request.mode) { costs[path[it].id] ?: 0L }
        }
        val ids = path.subList(range.first, range.last + 1).map { it.id }
        val timeline = if (ids.isEmpty()) {
            SessionTimeline(emptyList(), emptyMap())
        } else {
            val rowsById = ids.chunked(ChainPager.PAGE_SIZE)
                .flatMap { messages.getByIds(it) }.associateBy { it.id }
            val windowParts = ids.chunked(ChainPager.PAGE_SIZE).flatMap { parts.getByMessages(it) }
            val parts = StoredMessageParts(windowParts, ids.size, blobStore)
            val locked = messages.hasUserMessage(sessionId)
            val versions = ids.associateWith { id ->
                if (locked) {
                    listOf(id)
                } else {
                    val row = rowsById.getValue(id)
                    groups.getValue(row.slotId).sortedBy { it.versionIndex }.map { it.id }
                }
            }
            SessionTimeline(ids.map { parts.read(rowsById.getValue(it)) }, versions)
        }
        TimelineWindow(timeline, range.first > 0, path.size - (range.last + 1), path.getOrNull(anchor)?.id)
    }
}

private fun resolveAnchor(path: List<MessagePathRow>, rows: List<MessagePathRow>, id: String?): Int {
    if (id == null) return -1
    val exact = path.indexOfFirst { it.id == id }
    if (exact >= 0) return exact
    val old = rows.firstOrNull { it.id == id } ?: return -1
    val sameSlot = path.indexOfFirst { it.slotId == old.slotId }
    if (sameSlot >= 0) return sameSlot
    val prev = path.indexOfLast { it.slotOrder <= old.slotOrder }
    return if (prev >= 0) prev else if (path.isNotEmpty()) 0 else -1
}

private fun candidateRange(
    size: Int,
    anchor: Int,
    request: TimelineWindowRequest,
    savedEnd: Int,
): IntRange {
    if (anchor < 0) {
        if (request.mode == TimelineWindowMode.Before || request.mode == TimelineWindowMode.After) return 0 until 0
        return (size - ChainPager.PAGE_SIZE).coerceAtLeast(0) until size
    }
    return when (request.mode) {
        TimelineWindowMode.Around -> {
            val start = (anchor - RestoreBefore).coerceAtLeast(0)
            val end = maxOf(anchor + RestoreAfter, savedEnd).coerceAtMost(minOf(size - 1, start + ChainPager.PAGE_SIZE - 1))
            start..end
        }
        TimelineWindowMode.Before -> (anchor - ChainPager.PAGE_SIZE).coerceAtLeast(0) until anchor
        TimelineWindowMode.After -> (anchor + 1) until (anchor + 1 + ChainPager.PAGE_SIZE).coerceAtMost(size)
        TimelineWindowMode.Refresh -> {
            val last = if (request.lastId == null) size - 1 else maxOf(savedEnd, minOf(size - 1, anchor + RestoreAfter))
            anchor..last.coerceAtLeast(anchor)
        }
    }
}

private fun limitWindow(
    range: IntRange,
    anchor: Int,
    savedEnd: Int,
    mode: TimelineWindowMode,
    charsAt: (Int) -> Long,
): IntRange {
    val budget = ChainPager.PAGE_CHAR_BUDGET.toLong()
    if (mode == TimelineWindowMode.Around && anchor in range) {
        var start = anchor
        // Restore the saved screen's visible rows even if the last one puts it over a normal page budget.
        var end = savedEnd.coerceIn(anchor, range.last)
        var chars = (anchor..end).sumOf(charsAt)
        while (end < range.last && chars + charsAt(end + 1) <= budget) chars += charsAt(++end)
        while (start > range.first && chars + charsAt(start - 1) <= budget) chars += charsAt(--start)
        return start..end
    }
    val indices = if (mode == TimelineWindowMode.After) range else range.reversed()
    val iterator = indices.iterator()
    val first = iterator.nextInt()
    var last = first
    var chars = charsAt(first)
    while (iterator.hasNext()) {
        val index = iterator.nextInt()
        val next = charsAt(index)
        if (chars + next > budget) break
        chars += next
        last = index
    }
    return minOf(first, last)..maxOf(first, last)
}
