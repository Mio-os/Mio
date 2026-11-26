package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.isMessageSourceContinuation

/** Export of the single actual presentation commit slot, owned by the departed window. */
internal data class TimelineSnapshot(val timeline: TimelinePresentation, val rawSources: List<ChatMessage>)

internal fun bootstrapTimeline(
    snapshot: TimelineSnapshot?, rawMessages: List<ChatMessage>, releasedMessages: List<ChatMessage>,
    sources: Map<DocumentId, TextPresentation>, options: DisplayOptions, sessionId: String,
    projector: ChatPresentationProjector, consumer: ConsumerKey, streamingMessageId: String?,
    partKeys: Map<String, List<PartKey>>,
): TimelinePresentation? {
    val raw = rawMessages.associateBy { it.id }
    val canKeepOld = snapshot?.rawSources?.all { before -> raw[before.id]?.let { isMessageSourceContinuation(before, it) } == true } == true
    val prior = snapshot?.timeline?.documents?.takeIf { canKeepOld }.orEmpty()
    val documents = buildMap {
        for ((id, requested) in sources) {
            val config = if (id.partKey is PartKey.Thinking) options.copy(markdownEnabled = false, latexEnabled = false, htmlEnabled = false) else options
            val old = prior[id]?.takeIf { id.sessionId == sessionId && it.options == config && requested.releasedText.startsWith(it.s1Source) }
            val exact = old?.takeIf { it.s1Source == requested.releasedText && it.stamp.completionMode == requested.payloadStamp.completionMode }
            // Prefer the currently prepared source when the background checkpoint has grown.
            // A terminal cached face stays terminal: its mode mismatch still requires a new ack.
            val doc = exact ?: projector.getCached(requested.releasedText, config) ?: old ?: continue
            if (snapshot == null && doc.stamp.completionMode != requested.payloadStamp.completionMode) continue
            put(id, doc.copy(id = id, stamp = doc.stamp.copy(chainEpoch = requested.payloadStamp.chainEpoch, revision = 0)))
        }
    }
    // A cold page can synchronously adopt a fully prepared current cohort, never a partial
    // cache hit or a terminal semantic face relabelled as streaming repair.
    if (snapshot == null && documents.size != sources.size) return null
    if (documents.isEmpty() && sources.isNotEmpty()) return null
    val messages = releasedMessages.map { message -> message.copy(parts = message.timelineParts(partKeys).map { (key, part) ->
        val doc = documents[DocumentId(sessionId, message.id, key)]
        if (doc == null) part else when (part) {
            is ChatMessagePart.Text -> part.copy(content = doc.s1Source)
            is ChatMessagePart.Summary -> part.copy(content = doc.s1Source)
            is ChatMessagePart.Thinking -> part.copy(content = doc.s1Source)
            else -> part
        }
    }) }
    val projected = semanticLoadingRows(projector.projectRows(messages, documents, sessionId,
        streamingMessageId, consumer, partKeys), sources.keys, documents.keys, sessionId)
    val structure = structureTimelineRows(projected, messages, partKeys)
    val pending = sources.filter { (id, request) -> documents[id]?.let {
        it.s1Source != request.releasedText || it.stamp.completionMode != request.payloadStamp.completionMode
    } != false }.keys
    // All imported versions precede every new consumer commit. Completion mode is preserved.
    return TimelinePresentation(messages, documents, structure.rows, pending, 0, structure, partKeys, initialReady = true)
}
