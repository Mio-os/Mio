package com.mine.mio.feature.chat.message

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.presentation.*

internal fun timelineVisibleRows(
    timeline: TimelinePresentation, processes: TimelineProcessState, withMotion: Boolean = true,
    flowMessages: Set<String> = emptySet(),
    config: MessageDisplayConfig = MessageDisplayConfig(), readOnly: Boolean = false,
): List<ChatRow> {
    val messages = timeline.messages.associateBy { it.id }
    val visible = ArrayList<ChatRow>(timeline.rows.size)
    for (row in timeline.rows) {
        val message = messages[row.key.messageId] ?: continue
        val payload = row.payload
        if (message.role == ChatRole.User && message.source != MessageSource.USER) {
            if (payload is RowPayload.ChromePayload && payload.tag == "header") visible += row.copy(payload = RowPayload.ChromePayload("trigger"))
            continue
        }
        if (payload is RowPayload.PartPayload && payload.part is ChatMessagePart.Deliverable) continue
        // A disabled header/footer is absent from the row plan, rather than a zero-height
        // Lazy item. Its stable logical slot can return when the product actually shows it.
        val hiddenHeader = payload is RowPayload.ChromePayload && payload.tag == "header" &&
            message.role == ChatRole.User && !config.userAvatar
        val emptyFooter = payload is RowPayload.ChromePayload && payload.tag == "footer" && readOnly &&
            message.parts.none { it is ChatMessagePart.Deliverable } &&
            (!config.tokenStats || message.usage == null && message.stats == null)
        val process = timeline.structure.processOwners[row.key]
        val processHeader = payload is RowPayload.ChromePayload && payload.tag.startsWith("process:")
        if (process != null && !processHeader) {
            val active = process in processes.expanded || withMotion && (processes.faces[process]?.progress ?: 0f) > 0f
            if (!active) continue
        }
        val independentUserAttachment = message.role == ChatRole.User && payload is RowPayload.PartPayload &&
            (payload.part is ChatMessagePart.Image || payload.part is ChatMessagePart.Document)
        if (!hiddenHeader && !emptyFooter) visible += if (independentUserAttachment)
            row.copy(decoration = row.decoration.copy(surfaceRole = SurfaceRole.NONE)) else row
        if (payload is RowPayload.ChromePayload && payload.tag == "header" && message.id in flowMessages) {
            visible += ChatRow(RowKey(message.id, PartKey.Body(-3), "flow"), RowContentType.TOOL_ITEM,
                row.payloadRevision, SourceSpan.EMPTY, GroupDecoration(message.id + "/flow", SurfaceRole.PROCESS_CARD, 0, true, true),
                RowPayload.ChromePayload("flow"))
        }
    }
    return normalizeTimelineSurfaces(visible)
}
