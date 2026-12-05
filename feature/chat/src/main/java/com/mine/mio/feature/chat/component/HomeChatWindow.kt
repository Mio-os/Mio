package com.mine.mio.feature.chat.component

import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.ChatTimelineStore
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.HomeTextRecovery
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMessage
import com.mine.mio.feature.chat.message.parts.richtext.cachedPreparedMessage

internal val LocalHomeChatWindow = staticCompositionLocalOf<HomeChatWindow?> { null }
internal val LocalDepartureRead = staticCompositionLocalOf<DepartureRead?> { null }

internal data class DepartureRead(
    val position: SavedScroll, val following: Boolean, val rowKey: String, val rowOffset: Int, val source: ChatMessage,
) {
    fun resolve(messages: List<ChatMessage>): SavedScroll? {
        val current = position.dataIndexOf(messages)?.let(messages::get)
        if (current != null && (current.parts === source.parts || source.parts.indices.all { index ->
                source.parts[index].preservedBy(current.parts.getOrNull(index))
            })) return position
        val neighbour = listOfNotNull(position.previousId, position.lastVisibleId).filter { it != position.anchorId }
            .firstOrNull { id -> messages.any { it.id == id } } ?: return null
        return SavedScroll(neighbour, 0)
    }
}

private fun ChatMessagePart.preservedBy(now: ChatMessagePart?): Boolean = when {
    this == now -> true
    this is ChatMessagePart.Text && now is ChatMessagePart.Text -> now.content.startsWith(content)
    this is ChatMessagePart.Thinking && now is ChatMessagePart.Thinking -> now.content.startsWith(content)
    this is ChatMessagePart.Tool && now is ChatMessagePart.Tool ->
        running && name == now.name && (toolCallId == null || toolCallId == now.toolCallId) && now.arguments.startsWith(arguments)
    this is ChatMessagePart.A2ui && now is ChatMessagePart.A2ui -> now.raw.startsWith(raw)
    this is ChatMessagePart.WebSearch && now is ChatMessagePart.WebSearch -> report.channel == now.report.channel
    else -> false
}

/** One main navigation entry. Only an explicit departure to Home makes a window restorable. */
internal class HomeChatWindow {
    var onDeparture: ((String) -> DepartureRead?)? = null
    private var visible: Window? = null
    var departure: Window? = null
        private set
    var returnSource: Window? = null
        private set

    fun displayed(
        session: String, page: PreparedChatContent, markdown: Boolean, inputs: MarkdownDisplayInputs, media: MediaRepository?,
        tail: ChatMessage? = page.messages.lastOrNull(),
    ) {
        val previous = visible
        if (previous != null && previous.session == session && previous.markdown == markdown &&
            previous.display.markdown == inputs.markdown &&
            previous.display.skin?.scriptsStamp == inputs.skin?.scriptsStamp &&
            previous.display.macroStamp == inputs.macroStamp && previous.display.latex == inputs.latex
        ) {
            if (previous !== departure) { previous.page = page; previous.presentedTail = tail }
            return
        }
        val snapshot = inputs.copy(macro = inputs.macro?.forMessages(emptyList()))
        visible = Window(session, page, markdown, snapshot, media).also { it.presentedTail = tail }
    }

    fun leave(session: String?) {
        departure = visible?.takeIf { it.session == session }?.also {
            it.read = onDeparture?.invoke(it.session)
            it.recovery = null
        }
        returnSource = null
    }

    fun captureReturnSource(messages: List<ChatMessage>) {
        val trip = departure ?: return
        if (trip.recovery == null) trip.recovery = HomeTextRecovery(trip.presentedTail, messages.lastOrNull())
        returnSource = trip
    }

    fun returned() { departure = null }

    class Window(
        val session: String, var page: PreparedChatContent, val markdown: Boolean,
        val display: MarkdownDisplayInputs, private val media: MediaRepository?,
    ) {
        var read: DepartureRead? = null
            internal set
        internal var presentedTail: ChatMessage? = page.messages.lastOrNull()
        internal var recovery: HomeTextRecovery? = null
        private var revision = 0L

        // The normal window reload already prepares media and skin data before publication.
        // While Home covers this entry, prepare its newly settled rows at that same boundary.
        suspend fun prepareTimeline(
            messages: List<ChatMessage>, newerCount: Int, cache: FinalMarkdownCache, liveMessage: ChatMessage? = null,
        ) {
            val request = ++revision
            val previous = page
            val projected = if (newerCount == 0 && liveMessage != null) {
                ChatTimelineStore.upsertMessage(messages, liveMessage)
            } else messages
            val inputs = display.copy(macro = display.macro?.forMessages(projected), markdown = markdown)
            val needsBodies = markdown || inputs.skin?.scripts?.isNotEmpty() == true
            val bodies = if (needsBodies) messages.mapIndexed { index, message ->
                val depth = projected.lastIndex - index + newerCount
                message.id to (previous.bodies[message.id]?.takeIf { it.matches(message, depth, inputs) }
                    ?: cache.prepare(session, message, depth, inputs))
            }.toMap() else emptyMap()
            val images = messages.asSequence().filter { it.role == ChatRole.User }
                .flatMap { it.parts.asSequence().filterIsInstance<ChatMessagePart.Image>() }.map { it.url }.toSet()
            val missing = images - previous.sentImageSizes.keys
            val sizes = previous.sentImageSizes.filterKeys { it in images } +
                if (missing.isEmpty()) emptyMap() else media?.savedImageSizes(missing).orEmpty()
            if (request == revision) page = previous.copy(messages = messages, bodies = bodies, sentImageSizes = sizes)
        }

        fun restore(
            current: CachedContent, inputs: MarkdownDisplayInputs, useMarkdown: Boolean,
            saved: SavedScroll?, hasOlder: Boolean, newerCount: Int,
        ): PreparedChatContent? {
            if (markdown != useMarkdown) return null
            val source = current.messages
            val settled = if (newerCount == 0 && current.liveReplyId != null &&
                source.lastOrNull()?.id == current.liveReplyId
            ) source.dropLast(1) else source
            val bodies = mutableMapOf<String, PreparedMessage>()
            val sizes = page.sentImageSizes
            val needsBodies = useMarkdown || inputs.skin?.scripts?.isNotEmpty() == true
            // Never replay departed messages or an old version. Reuse only matching render products.
            fun ready(index: Int): Boolean {
                val message = settled[index]
                if (message.role == ChatRole.User && message.parts.any { it is ChatMessagePart.Image && it.url !in sizes }) return false
                if (!needsBodies) return true
                val depth = source.lastIndex - index + newerCount
                bodies[message.id] = page.bodies[message.id]?.takeIf { it.matches(message, depth, inputs) }
                    ?: cachedPreparedMessage(message, depth, inputs) ?: return false
                return true
            }
            var first = 0
            var end = 0
            if (settled.isNotEmpty()) {
                val readIndex = saved?.dataIndexOf(settled)
                val anchor = if (readIndex == null) {
                    settled.indices.reversed().firstOrNull(::ready) ?: return null
                } else {
                    if (!ready(readIndex)) return null
                    readIndex
                }
                first = anchor
                end = anchor + 1
                while (first > 0 && ready(first - 1)) first--
                while (end < settled.size && ready(end)) end++
            }
            val atTail = end == settled.size
            return PreparedChatContent(settled.subList(first, end), current.versions, bodies, first == 0 && hasOlder,
                newerCount + settled.size - end, canLoadNewer = atTail, tailReady = atTail, sentImageSizes = sizes)
        }
    }
}
