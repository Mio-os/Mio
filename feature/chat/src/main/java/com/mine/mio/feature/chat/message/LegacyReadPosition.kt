package com.mine.mio.feature.chat.message

import androidx.compose.ui.unit.Density
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.presentation.ReadAnchor
import com.mine.mio.feature.chat.message.presentation.RowPayload
import com.mine.mio.feature.chat.message.presentation.TimelinePresentation

// One boundary adapter for previously persisted block ordinals. A missing semantic document
// means "not prepared yet", never "use this ordinal as a new Lazy row index".
internal fun adaptLegacyReadPosition(
    saved: SavedScroll, timeline: TimelinePresentation, rawMessages: List<ChatMessage>, sessionId: String,
    screenWidthDp: Int, density: Density, viewportTopPx: Int,
): SavedScroll? {
    val legacy = saved.block?.takeIf { saved.readAnchor == null } ?: return saved
    val message = rawMessages.firstOrNull { it.id == saved.anchorId } ?: return null
    val part = PartKeyMapper.map(message.parts).getOrNull(legacy.part)?.first
        ?: return saved.copy(offset = 0, block = null)
    val candidates = timeline.rows.filter { it.key.messageId == saved.anchorId && it.key.partKey == part }
    val anchor = if (legacy.ordinal >= 0) {
        val doc = timeline.documents[DocumentId(sessionId, message.id, part)] ?: return null
        val block = doc.blocks.getOrNull(legacy.ordinal) ?: return saved.copy(offset = 0, block = null)
        ReadAnchor(message.id, part, block.blockId, block.s1Span, expanded = legacy.expanded)
    } else {
        val process = candidates.firstNotNullOfOrNull { timeline.structure.processOwners[it.key] }
        val row = if (process != null) timeline.rows.firstOrNull {
            timeline.structure.processOwners[it.key] == process &&
                (it.payload as? RowPayload.ChromePayload)?.tag?.startsWith("process:") == true
        } else candidates.firstOrNull { it.payload !is RowPayload.ChromePayload }
        row ?: return null
        ReadAnchor(message.id, row.key.partKey, row.key.blockSlotId, row.s1Span, expanded = legacy.expanded)
    }
    val covered = timeline.rows.filter { row -> row.key.messageId == anchor.messageId && row.key.partKey == anchor.partKey &&
        (row.key.blockSlotId == anchor.blockSlotId || !anchor.s1Span.isEmpty && row.s1Span.overlaps(anchor.s1Span)) }
    // Pixel offsets belong to the old block's measured geometry. Once split into several
    // virtual rows, retain its source start; the old format contains no character coordinate.
    val sameMetrics = legacy.width == screenWidthDp && legacy.fontScale == density.fontScale && legacy.density == density.density
    val process = covered.firstOrNull()?.let { timeline.structure.processOwners[it.key] }
    val wholeProcessWasSplit = process != null && timeline.rows.count { timeline.structure.processOwners[it.key] == process } > 1
    val offset = if (sameMetrics && covered.size == 1 && !wholeProcessWasSplit) legacy.offset else 0
    return saved.copy(offset = offset, block = null, readAnchor = anchor.copy(
        viewportOffsetPx = viewportTopPx, innerScrollPx = offset, textPosition = false))
}
