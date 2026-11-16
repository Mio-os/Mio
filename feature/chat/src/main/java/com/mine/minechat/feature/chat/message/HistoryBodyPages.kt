package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownParseCache
import com.mine.minechat.feature.chat.message.parts.richtext.bodyPageEnd

private const val MinHistoryBodyChars = 2_048
internal val LocalHistoryBodyPages = staticCompositionLocalOf<HistoryBodyPages?> { null }

internal class HistoryBodyPages(
    private val part: Int,
    private val blockCount: Int,
    private val prefix: IntArray,
) {
    private var ranges by mutableStateOf(bodyRowRanges(0 until if (prefix.isEmpty()) blockCount else bodyPageEnd(prefix, 0)))
    private val end: Int get() = ranges.last().last + 1
    val remaining: Int get() = blockCount - end

    fun slices(): List<ReadBodySlice> = buildList {
        add(ReadBodySlice(ReadSlice.Head, part))
        ranges.forEach { add(ReadBodySlice(ReadSlice.Body, part, it)) }
        if (remaining > 0) add(ReadBodySlice(ReadSlice.LoadAfter, part))
        add(ReadBodySlice(ReadSlice.Tail, part))
    }

    fun loadNext() {
        ranges = ranges + bodyRowRanges(end until bodyPageEnd(prefix, end))
    }
}

internal data class MessageReadRow(
    val index: Int,
    val slice: ReadBodySlice? = null,
    val history: HistoryBodyPages? = null,
)

// Keep the row shape once a message has entered the list, including a cache miss or a live reply.
// A prepend must not turn a previously displayed full bubble into slices and invalidate its anchor.
internal class HistoryBodyRows {
    private data class Entry(val parts: List<ChatMessagePart>, val body: HistoryBodyPages?, val wasLive: Boolean)
    private val plansById = mutableMapOf<String, Entry>()

    fun update(
        messages: List<ChatMessage>,
        savedAnchor: String?,
        liveId: String?,
        latex: Boolean,
        enabled: Boolean,
    ): Map<String, HistoryBodyPages> {
        val ids = messages.mapTo(mutableSetOf()) { it.id }
        plansById.keys.retainAll(ids)
        return buildMap {
            for (message in messages) {
                if (message.role != ChatRole.Assistant || message.id == savedAnchor) continue
                val previous = plansById[message.id]
                val entry = when {
                    message.id == liveId || previous?.wasLive == true -> Entry(message.parts, null, wasLive = true)
                    previous != null && previous.parts == message.parts -> previous
                    else -> Entry(message.parts, if (enabled) historyBody(message, latex) else null, wasLive = false)
                }
                plansById[message.id] = entry
                entry.body?.let { put(message.id, it) }
            }
        }
    }
}

@Composable
internal fun rememberMessageReadRows(
    sid: String,
    messages: List<ChatMessage>,
    savedAnchor: String?,
    restoredSlices: List<ReadBodySlice>,
    generating: Boolean,
    latex: Boolean,
    splitHistory: Boolean,
): List<MessageReadRow> {
    val history = remember(sid, latex, splitHistory) { HistoryBodyRows() }
    val liveId = messages.lastOrNull()?.id.takeIf { generating }
    val plans = remember(history, messages, liveId, savedAnchor) {
        history.update(messages, savedAnchor, liveId, latex, splitHistory)
    }
    val rows by remember(messages, restoredSlices, plans, savedAnchor) {
        derivedStateOf { messageReadRows(messages, savedAnchor, restoredSlices, plans) }
    }
    return rows
}

private fun historyBody(message: ChatMessage, latex: Boolean): HistoryBodyPages? {
    // Render-side transformations can change the block ordinals. Those messages retain their own renderer.
    if (message.parts.any { it is ChatMessagePart.WebSearch }) return null
    val texts = message.parts.withIndex().filter { (_, part) -> part is ChatMessagePart.Text && part.content.isNotBlank() }
    val (index, part) = texts.singleOrNull() ?: return null
    val text = (part as ChatMessagePart.Text).content
    if (text.length < MinHistoryBodyChars) return null
    val artifact = MarkdownParseCache.get(text, latex) ?: return null
    if (artifact.blocks.size <= 1) return null
    return HistoryBodyPages(index, artifact.blocks.size, artifact.blockPrefixChars)
}

internal fun messageReadRows(
    messages: List<ChatMessage>,
    restoredAnchor: String?,
    restoredSlices: List<ReadBodySlice>,
    historyBodies: Map<String, HistoryBodyPages>,
): List<MessageReadRow> = buildList {
    messages.forEachIndexed { index, message ->
        val history = historyBodies[message.id]
        when {
            message.id == restoredAnchor && restoredSlices.isNotEmpty() ->
                restoredSlices.forEach { add(MessageReadRow(index, it)) }
            history != null -> history.slices().forEach { add(MessageReadRow(index, it, history)) }
            else -> add(MessageReadRow(index))
        }
    }
}
