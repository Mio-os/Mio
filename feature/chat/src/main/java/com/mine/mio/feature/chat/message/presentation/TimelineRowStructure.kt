package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.parts.ChainStep
import com.mine.mio.feature.chat.message.parts.MessagePartBlock
import com.mine.mio.feature.chat.message.parts.groupMessageParts
import com.mine.mio.feature.chat.message.parts.pairToolImages

internal data class TimelineRowStructure(
    val rows: List<ChatRow>,
    val processSteps: Map<String, List<ChatMessagePart>>,
    val processOwners: Map<RowKey, String>,
    val toolImages: Map<RowKey, List<ChatMessagePart.Image>>,
)

/** Process headers own folds; each thought/tool remains an independent Lazy row. */
internal fun structureTimelineRows(rows: List<ChatRow>, messages: List<ChatMessage>,
    partKeys: Map<String, List<PartKey>> = emptyMap()): TimelineRowStructure {
    val steps = linkedMapOf<String, List<ChatMessagePart>>()
    val owners = linkedMapOf<RowKey, String>()
    val images = linkedMapOf<RowKey, List<ChatMessagePart.Image>>()
    val consumedImages = mutableSetOf<RowKey>()
    val headers = mutableMapOf<RowKey, ChatRow>()
    val lastInGroup = mutableSetOf<RowKey>()
    val byPart = rows.groupBy { it.key.messageId to it.key.partKey }
    for (message in messages) {
        val keyed = message.timelineParts(partKeys)
        message.parts.groupMessageParts().filterIsInstance<MessagePartBlock.ThinkingBlock>().forEach { group ->
            val firstKey = keyed[group.partIndex].first
            val id = "${message.id}/process:$firstKey"
            steps[id] = group.steps
            var index = group.partIndex
            fun take(part: ChatMessagePart): ChatRow {
                while (keyed[index].second !== part) index++
                return byPart.getValue(message.id to keyed[index++].first).single()
            }
            val members = mutableListOf<ChatRow>()
            pairToolImages(group.steps).forEach { step -> when (step) {
                is ChainStep.Think -> members += take(step.part)
                is ChainStep.StandaloneImage -> members += take(step.part)
                is ChainStep.Tool -> {
                    val tool = take(step.part)
                    members += tool
                    if (step.images.isNotEmpty()) images[tool.key] = step.images
                    step.images.forEach { consumedImages += take(it).key }
                }
            } }
            val first = members.first()
            val headerKey = RowKey(message.id, firstKey, "process-header")
            owners[headerKey] = id
            members.forEach { owners[it.key] = id }
            lastInGroup += members.last().key
            headers[first.key] = first.copy(key = headerKey, contentType = RowContentType.HEADER,
                payloadRevision = members.maxOf { it.payloadRevision }, s1Span = SourceSpan.EMPTY,
                decoration = GroupDecoration(message.id, SurfaceRole.ASSISTANT_BODY, 0, true, false),
                payload = RowPayload.ChromePayload("process:$id"))
        }
    }
    val output = mutableListOf<ChatRow>()
    val byMessage = rows.groupBy { it.key.messageId }
    messages.forEach { message ->
        val messageRows = byMessage[message.id].orEmpty()
        if (messageRows.isEmpty()) return@forEach
        messageRows.forEach rowLoop@ { row ->
            if (row.key in consumedImages) return@rowLoop
            headers[row.key]?.let(output::add)
            val group = owners[row.key]
            val decorated = if (group == null) row else row.copy(decoration =
                GroupDecoration(message.id, SurfaceRole.ASSISTANT_BODY, 0, false, row.key in lastInGroup))
            output += boundedTimelineRows(decorated)
        }
        if (messageRows.none { it.key.partKey == PartKey.Body(-2) && it.key.blockSlotId == "footer" }) {
            output += ChatRow(RowKey(message.id, PartKey.Body(-2), "footer"), RowContentType.FOOTER, 1L,
                SourceSpan.EMPTY, GroupDecoration(message.id, SurfaceRole.NONE, 0, true, true), RowPayload.ChromePayload("footer"))
        }
    }
    return TimelineRowStructure(normalizeTimelineSurfaces(output), steps, owners, images)
}

internal fun normalizeTimelineSurfaces(rows: List<ChatRow>): List<ChatRow> {
    val result = rows.toMutableList()
    val segments = mutableMapOf<Pair<String, SurfaceRole>, Int>()
    var start = 0
    while (start < rows.size) {
        val first = rows[start].decoration
        if (first.surfaceRole == SurfaceRole.NONE) { start++; continue }
        val identity = first.surfaceOwnerId to first.surfaceRole
        var end = start + 1
        while (end < rows.size && rows[end].decoration.let { it.surfaceOwnerId to it.surfaceRole } == identity) end++
        val segment = segments.getOrDefault(identity, 0)
        segments[identity] = segment + 1
        for (index in start until end) result[index] = rows[index].copy(decoration = rows[index].decoration.copy(
            continuousSegment = segment, isFirstInSurface = index == start, isLastInSurface = index == end - 1))
        start = end
    }
    return result
}
