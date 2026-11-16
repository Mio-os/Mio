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
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownArtifact
import com.mine.minechat.feature.chat.message.parts.richtext.LocalPreparedMarkdownWindow
import com.mine.minechat.feature.chat.message.parts.richtext.PreparedMarkdown
import com.mine.minechat.feature.chat.message.parts.withInlineSearchCitations
import com.mine.minechat.feature.chat.message.parts.richtext.bodyPageEnd
import com.mine.minechat.feature.chat.message.parts.richtext.bodyPageStart

private const val MinHistoryBodyChars = 2_048
internal val LocalHistoryBodyPages = staticCompositionLocalOf<HistoryBodyPages?> { null }

internal class HistoryBodyPages(
    val part: Int,
    private val blockCount: Int,
    private val prefix: IntArray,
    private val artifact: MarkdownArtifact? = null,
    fromEnd: Boolean = false,
) {
    private val initial = when {
        prefix.isEmpty() -> 0 until blockCount
        fromEnd -> bodyPageStart(prefix, blockCount) until blockCount
        else -> 0 until bodyPageEnd(prefix, 0)
    }
    private var ranges by mutableStateOf(bodyRowRanges(initial))
    val remainingBefore: Int get() = ranges.first().first
    private val end: Int get() = ranges.last().last + 1
    val remaining: Int get() = blockCount - end

    fun slices(): List<ReadBodySlice> = buildList {
        if (remainingBefore > 0) add(ReadBodySlice(ReadSlice.LoadBefore, part))
        ranges.forEach { add(ReadBodySlice(ReadSlice.Body, part, it, artifact = artifact)) }
        if (remaining > 0) add(ReadBodySlice(ReadSlice.LoadAfter, part))
    }

    fun loadNext() {
        ranges = ranges + bodyRowRanges(end until bodyPageEnd(prefix, end))
    }

    fun loadPrevious() {
        val start = remainingBefore
        ranges = bodyRowRanges(bodyPageStart(prefix, start) until start) + ranges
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
    private data class Entry(
        val parts: List<ChatMessagePart>,
        val prepared: PreparedMarkdown?,
        val body: List<HistoryBodyPages>,
        val wasLive: Boolean,
    )
    private val plansById = mutableMapOf<String, Entry>()

    fun update(
        messages: List<ChatMessage>,
        savedAnchor: String?,
        liveId: String?,
        latex: Boolean,
        enabled: Boolean,
        prepared: Map<String, PreparedMarkdown>,
        coldTail: Boolean,
    ): Map<String, List<HistoryBodyPages>> {
        val ids = messages.mapTo(mutableSetOf()) { it.id }
        plansById.keys.retainAll(ids)
        return buildMap {
            for (message in messages) {
                if (message.role != ChatRole.Assistant || message.id == savedAnchor) continue
                val previous = plansById[message.id]
                val ready = prepared[message.id]
                val entry = when {
                    message.id == liveId || previous?.wasLive == true -> Entry(message.parts, ready, emptyList(), true)
                    previous != null && previous.parts == message.parts && previous.prepared?.parts == ready?.parts -> previous
                    else -> Entry(
                        message.parts, ready,
                        if (enabled) historyBody(message, ready, latex, coldTail && message === messages.last()) else emptyList(),
                        false,
                    )
                }
                plansById[message.id] = entry
                if (entry.body.isNotEmpty()) put(message.id, entry.body)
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
    coldTail: Boolean,
): List<MessageReadRow> {
    val history = remember(sid, latex, splitHistory) { HistoryBodyRows() }
    val prepared = LocalPreparedMarkdownWindow.current
    val liveId = messages.lastOrNull()?.id.takeIf { generating }
    val plans = remember(history, messages, liveId, savedAnchor, prepared, coldTail) {
        history.update(messages, savedAnchor, liveId, latex, splitHistory, prepared, coldTail)
    }
    val rows by remember(messages, restoredSlices, plans, savedAnchor) {
        derivedStateOf { messageReadRows(messages, savedAnchor, restoredSlices, plans) }
    }
    return rows
}

private fun historyBody(message: ChatMessage, prepared: PreparedMarkdown?, latex: Boolean, fromEnd: Boolean): List<HistoryBodyPages> {
    val parts = prepared?.parts ?: message.parts.withInlineSearchCitations()
    val texts = parts.withIndex().filter { (_, part) -> part is ChatMessagePart.Text && part.content.isNotBlank() }
    if (texts.sumOf { (_, part) -> (part as ChatMessagePart.Text).content.length } < MinHistoryBodyChars) return emptyList()
    return texts.mapNotNull { (index, part) ->
        val text = (part as ChatMessagePart.Text).content
        val artifact = prepared?.artifact(index, text, latex) ?: MarkdownParseCache.get(text, latex)
            ?: return@mapNotNull null
        if (artifact.blocks.isEmpty()) return@mapNotNull null
        HistoryBodyPages(index, artifact.blocks.size, artifact.blockPrefixChars, artifact, fromEnd)
    }
}

internal fun messageReadRows(
    messages: List<ChatMessage>,
    restoredAnchor: String?,
    restoredSlices: List<ReadBodySlice>,
    historyBodies: Map<String, List<HistoryBodyPages>>,
): List<MessageReadRow> = buildList {
    messages.forEachIndexed { index, message ->
        val history = historyBodies[message.id]
        when {
            message.id == restoredAnchor && restoredSlices.isNotEmpty() ->
                restoredSlices.forEach { add(MessageReadRow(index, it)) }
            history != null -> {
                add(MessageReadRow(index, ReadBodySlice(ReadSlice.Head, history.first().part), history.first()))
                history.forEachIndexed { partIndex, page ->
                    if (partIndex > 0) {
                        val previous = history[partIndex - 1]
                        add(MessageReadRow(index, ReadBodySlice(ReadSlice.Between, previous.part, endPart = page.part), page))
                    }
                    page.slices().forEach { add(MessageReadRow(index, it, page)) }
                }
                add(MessageReadRow(index, ReadBodySlice(ReadSlice.Tail, history.last().part), history.last()))
            }
            else -> add(MessageReadRow(index))
        }
    }
}
