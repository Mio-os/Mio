package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.message.isMessageSourceContinuation
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.ChatDocumentCompiler
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import kotlinx.coroutines.channels.Channel

internal data class TimelineInput(
    val messages: List<ChatMessage>,
    val sources: Map<DocumentId, TextPresentation>,
    val options: DisplayOptions,
    val streamingMessageId: String?,
    val partKeys: Map<String, List<PartKey>> = emptyMap(),
)

internal data class TimelinePresentation(
    val messages: List<ChatMessage> = emptyList(),
    val documents: Map<DocumentId, ChatDocument> = emptyMap(),
    val rows: List<ChatRow> = emptyList(),
    val pendingDocuments: Set<DocumentId> = emptySet(),
    val revision: Long = 0,
    val structure: TimelineRowStructure = TimelineRowStructure(emptyList(), emptyMap(), emptyMap(), emptyMap()),
    val partKeys: Map<String, List<PartKey>> = emptyMap(),
    val initialReady: Boolean = false,
)

/** The page has one commit slot. Parsing runs outside composition and never cancels a legal
 * append-prefix result merely because another network chunk arrived while it was compiling. */
internal class TimelineDocuments(
    private val projector: ChatPresentationProjector,
    private val consumer: ConsumerKey,
    private val sessionId: String,
    initial: TimelinePresentation? = null,
) {
    private val requests = Channel<TimelineInput>(Channel.CONFLATED)
    private val compilers = mutableMapOf<DocumentId, ChatDocumentCompiler>()
    private val documents = initial?.documents?.toMutableMap() ?: mutableMapOf<DocumentId, ChatDocument>()
    private var active: TimelineInput? = null
    private var revision = 0L
    private var preparingInitial = initial == null
    private var initialCheckpoint: TimelineInput? = null
    var beforeCommit: () -> Unit = {}
    var current by mutableStateOf(initial ?: TimelinePresentation())
        private set

    fun submit(input: TimelineInput) {
        if (input == active) return
        if (!preparingInitial && current.messages.isEmpty() && input.messages.isNotEmpty()) {
            preparingInitial = true
            current = current.copy(initialReady = false)
        }
        if (preparingInitial) {
            val checkpoint = initialCheckpoint
            if (checkpoint == null || checkpoint.messages.isEmpty() && input.messages.isNotEmpty() ||
                !continuesCheckpoint(checkpoint, input)) {
                initialCheckpoint = input.copy(messages = input.messages.toList(), sources = input.sources.toMap(),
                    partKeys = input.partKeys.mapValues { it.value.toList() })
            }
        }
        active = input
        requests.trySend(input)
    }

    suspend fun consume() {
        for (request in requests) {
            if (preparingInitial) {
                val checkpoint = initialCheckpoint ?: continue
                prepare(checkpoint, initial = true)
                if (initialCheckpoint !== checkpoint || !publish(checkpoint, requireComplete = true)) continue
                preparingInitial = false
                initialCheckpoint = null
                val latest = active ?: continue
                if (latest !== checkpoint && latest != checkpoint) prepare(latest, initial = false)
            } else prepare(request, initial = false)
        }
    }

    private suspend fun prepare(request: TimelineInput, initial: Boolean) {
        documents.keys.retainAll(active?.sources?.keys.orEmpty())
        compilers.keys.retainAll(active?.sources?.keys.orEmpty())
        for ((id, source) in request.sources) {
            if (initial && initialCheckpoint !== request) return
            val previous = documents[id]
            val options = request.optionsFor(id)
            if (previous?.stamp == source.payloadStamp && previous.options == options && previous.s1Source == source.releasedText) continue
            val doc = projector.getCachedForRequest(id, source.payloadStamp, source.releasedText, options)
                ?: projector.compileIncremental(compilers.getOrPut(id) { ChatDocumentCompiler() },
                    id, source.payloadStamp, options, source.releasedText)
            if (initial && initialCheckpoint !== request) return
            val latest = active ?: return
            val target = latest.sources[id] ?: continue
            if (latest.optionsFor(id) != doc.options || target.payloadStamp.chainEpoch != doc.stamp.chainEpoch ||
                !target.releasedText.startsWith(doc.s1Source)) continue
            val committed = documents[id]
            if (committed != null && committed.stamp.chainEpoch == doc.stamp.chainEpoch &&
                committed.stamp.revision > doc.stamp.revision) continue
            documents[id] = doc
            if (!initial) publish(latest)
        }
        if (!initial) active?.let { publish(it) }
    }

    private fun continuesCheckpoint(before: TimelineInput, after: TimelineInput): Boolean {
        if (before.options != after.options) return false
        val messages = after.messages.associateBy { it.id }
        if (before.messages.any { message -> messages[message.id]?.let { isMessageSourceContinuation(message, it) } != true }) return false
        return before.sources.all { (id, source) -> after.sources[id]?.let { actual ->
            source.payloadStamp.chainEpoch == actual.payloadStamp.chainEpoch && actual.releasedText.startsWith(source.releasedText)
        } == true }
    }

    private fun publish(input: TimelineInput, requireComplete: Boolean = false): Boolean {
        val ready = documents.filter { (id, doc) ->
            val target = input.sources[id]
            target != null && target.payloadStamp.chainEpoch == doc.stamp.chainEpoch &&
                target.releasedText.startsWith(doc.s1Source) && input.optionsFor(id) == doc.options
        }
        val retained = current.documents.filterKeys { it in input.sources && it !in ready }
        val delivered = retained + ready
        val pending = input.sources.filter { (id, source) ->
            val doc = delivered[id]
            doc == null || doc.options != input.optionsFor(id) || doc.stamp.chainEpoch != source.payloadStamp.chainEpoch ||
                doc.s1Source != source.releasedText || doc.stamp.completionMode != source.payloadStamp.completionMode
        }.keys
        // The cold cohort is frozen. Later parts/tokens wait for the next commit rather
        // than adding empty historical bubbles or moving this first-readiness target.
        if (requireComplete && pending.isNotEmpty()) return false
        val presentedMessages = input.messages.map { message ->
            val parts = message.timelineParts(input.partKeys).map { (key, part) ->
                val id = DocumentId(sessionId, message.id, key)
                val old = delivered[id]
                if (old == null) part else when (part) {
                    is com.mine.mio.core.model.ChatMessagePart.Text -> part.copy(content = old.s1Source)
                    is com.mine.mio.core.model.ChatMessagePart.Summary -> part.copy(content = old.s1Source)
                    is com.mine.mio.core.model.ChatMessagePart.Thinking -> part.copy(content = old.s1Source)
                    else -> part
                }
            }
            message.copy(parts = parts)
        }
        val projected = projector.projectRows(presentedMessages, delivered, sessionId, input.streamingMessageId, consumer, input.partKeys)
        // After the coherent initial face, newly introduced live parts can await their own
        // semantic source without replaying or replacing any already readable document.
        val rows = semanticLoadingRows(projected, input.sources.keys, delivered.keys, sessionId)
        val structured = structureTimelineRows(rows, presentedMessages, input.partKeys)
        beforeCommit()
        current = TimelinePresentation(presentedMessages, delivered, structured.rows, pending, ++revision, structured, input.partKeys, initialReady = true)
        return true
    }
}

// Thinking remains literal text. It shares source identity, reveal and compilation ownership
// with body documents while keeping its existing fold and tool-process presentation.
private fun TimelineInput.optionsFor(id: DocumentId): DisplayOptions =
    if (id.partKey is PartKey.Thinking) options.copy(markdownEnabled = false, latexEnabled = false, htmlEnabled = false) else options
