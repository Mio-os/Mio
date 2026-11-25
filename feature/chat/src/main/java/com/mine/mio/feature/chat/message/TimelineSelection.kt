package com.mine.mio.feature.chat.message

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.documentSelectionText
import com.mine.mio.feature.chat.message.presentation.TimelinePresentation
import com.mine.mio.feature.chat.message.presentation.timelineParts

internal data class TimelineSelectionDocuments(
    val bodies: Map<String, MessageSelectionBody>,
    val canonical: Map<DocumentId, CanonicalSelectionDocument>,
)

/** Canonical separators and offsets are produced from document structure, never by searching
 * text. Equal paragraphs/parts therefore retain distinct, exact document coordinates. */
internal fun timelineSelectionDocuments(
    timeline: TimelinePresentation, sessionId: String, config: MessageDisplayConfig,
): TimelineSelectionDocuments {
    val bodies = LinkedHashMap<String, MessageSelectionBody>()
    val canonical = LinkedHashMap<DocumentId, CanonicalSelectionDocument>()
    for (message in timeline.messages) {
        val pieces = ArrayList<String>()
        val original = ArrayList<String>()
        var length = 0
        for ((key, part) in message.timelineParts(timeline.partKeys)) {
            if (part is ChatMessagePart.Thinking) {
                val id = DocumentId(sessionId, message.id, key)
                timeline.documents[id]?.let { canonical[id] = CanonicalSelectionDocument(it, 0) }
                continue // Thinking is a separate read document, outside the answer copy body.
            }
            val source = when (part) {
                is ChatMessagePart.Text -> part.content
                is ChatMessagePart.Summary -> part.content
                else -> continue
            }
            if (source.isBlank()) continue
            original += source
            val id = DocumentId(sessionId, message.id, key)
            val document = timeline.documents[id] ?: continue
            val text = documentSelectionText(document)
            if (text.isBlank()) {
                // An inline image can have visible fallback alt but no S3 text.
                // It still needs its real document to mark that text noncopyable.
                canonical[id] = CanonicalSelectionDocument(document, length)
                continue
            }
            if (pieces.isNotEmpty()) length++
            canonical[id] = CanonicalSelectionDocument(document, length)
            pieces += text
            length += text.length
        }
        if (original.isNotEmpty()) bodies[message.id] = MessageSelectionBody(original,
            config.markdownEnabled, config.latexEnabled, config.htmlEnabled, pieces.joinToString("\n"))
    }
    return TimelineSelectionDocuments(bodies, canonical)
}
