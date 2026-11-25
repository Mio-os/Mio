package com.mine.mio.feature.chat.component

import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.LiveGeneration
import com.mine.mio.feature.chat.withLive
import com.mine.mio.feature.chat.message.isMessageSourceContinuation
import com.mine.mio.feature.chat.message.presentation.TimelinePresentation
import com.mine.mio.feature.chat.message.presentation.TimelineSnapshot
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.HomeTextRecovery
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownDisplayInputs

internal val LocalHomeChatWindow = staticCompositionLocalOf<HomeChatWindow?> { null }
internal val LocalDepartureRead = staticCompositionLocalOf<DepartureRead?> { null }

internal data class DepartureRead(
    val position: SavedScroll, val following: Boolean, val rowKey: String, val rowOffset: Int, val source: ChatMessage,
) {
    fun resolve(messages: List<ChatMessage>): SavedScroll? {
        val current = position.dataIndexOf(messages)?.let(messages::get)
        if (current != null && isMessageSourceContinuation(source, current)) return position
        val neighbour = listOfNotNull(position.previousId, position.lastVisibleId).filter { it != position.anchorId }
            .firstOrNull { id -> messages.any { it.id == id } } ?: return null
        return SavedScroll(neighbour, 0)
    }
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
            previous.display.skin?.scriptsStamp == inputs.skin?.scriptsStamp &&
            previous.display.macroStamp == inputs.macroStamp && previous.display.latex == inputs.latex &&
            previous.display.html == inputs.html
        ) {
            if (previous !== departure) { previous.page = page; previous.presentedTail = tail }
            return
        }
        val snapshot = inputs.copy(macro = inputs.macro?.forMessages(emptyList()))
        visible = Window(session, page, markdown, snapshot, media).also { it.presentedTail = tail }
    }

    fun presented(session: String, timeline: TimelinePresentation, rawSources: List<ChatMessage>) {
        visible?.takeIf { it.session == session && it !== departure }?.let {
            it.presentation = TimelineSnapshot(timeline, rawSources.toList())
        }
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
        internal var presentation: TimelineSnapshot? = null
        private var revision = 0L

        // The normal window reload already prepares media and skin data before publication.
        // While Home covers this entry, prepare its newly settled rows at that same boundary.
        suspend fun prepareTimeline(
            messages: List<ChatMessage>, newerCount: Int, cache: FinalMarkdownCache, live: LiveGeneration? = null,
        ) {
            val request = ++revision
            val previous = page
            val projected = if (newerCount == 0) messages.withLive(live) else messages
            val inputs = display.copy(macro = display.macro?.forMessages(projected))
            val bodies = if (markdown) messages.mapIndexed { index, message ->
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

    }
}
