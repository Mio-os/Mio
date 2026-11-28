package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.feature.chat.message.parts.richtext.LocalPreparedMarkdownWindow
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMarkdown
import com.mine.mio.feature.chat.message.parts.LocalFinishingReplies
import com.mine.mio.feature.chat.message.parts.MessagePartBlock
import com.mine.mio.feature.chat.message.parts.groupMessageParts
import com.mine.mio.feature.chat.message.parts.isVisibleAssistantBlock
import com.mine.mio.feature.chat.message.parts.readPartIndex
import com.mine.mio.feature.chat.message.parts.withInlineSearchCitations
import com.mine.mio.feature.chat.message.parts.richtext.BodyBlocksPerFrame
import com.mine.mio.core.contentui.render.bodyPageEnd
import com.mine.mio.feature.chat.message.parts.richtext.bodyPageStart

private const val MinHistoryBodyChars = 2_048
// 多轮思考/工具穿插的大回合即使总文本不足 2,048 字，也按可见块惰性拆行，避免首入屏一次挂载几十个折叠头与短段。
private const val MinHistoryVisibleBlocks = 6
internal val LocalHistoryBodyPages = compositionLocalOf<HistoryBodyPages?> { null }

internal class HistoryBodyPages(
    val part: Int,
    private val blockCount: Int,
    private val prefix: IntArray,
    private val artifact: MarkdownArtifact? = null,
    fromEnd: Boolean = false,
    private val groupSize: Int = BodyBlocksPerFrame,
) {
    private val initial = when {
        prefix.isEmpty() -> 0 until blockCount
        fromEnd -> bodyPageStart(prefix, blockCount) until blockCount
        else -> 0 until bodyPageEnd(prefix, 0)
    }
    private var ranges by mutableStateOf(bodyRowRanges(initial, groupSize, artifact?.blocks))
    val remainingBefore: Int get() = ranges.first().first
    private val end: Int get() = ranges.last().last + 1
    val remaining: Int get() = blockCount - end

    fun slices(): List<ReadBodySlice> = buildList {
        if (remainingBefore > 0) add(ReadBodySlice(ReadSlice.LoadBefore, part))
        ranges.forEach { add(ReadBodySlice(ReadSlice.Body, part, it, artifact = artifact)) }
        if (remaining > 0) add(ReadBodySlice(ReadSlice.LoadAfter, part))
    }

    fun loadNext() {
        ranges = ranges + bodyRowRanges(end until bodyPageEnd(prefix, end), groupSize, artifact?.blocks)
    }

    fun loadPrevious() {
        val start = remainingBefore
        ranges = bodyRowRanges(bodyPageStart(prefix, start) until start, groupSize, artifact?.blocks) + ranges
    }
}

internal data class MessageReadRow(
    val index: Int,
    val slice: ReadBodySlice? = null,
    val history: HistoryBodyPages? = null,
) {
    fun key(messages: List<ChatMessage>): String = messages[index].id.let { slice?.key(it) ?: it }
}

internal data class MessageBodyPlan(val parts: List<Int>, val pages: Map<Int, HistoryBodyPages>)

// Keep the row shape once a message has entered the list, including a cache miss or a live reply.
// A prepend must not turn a previously displayed full bubble into slices and invalidate its anchor.
internal class HistoryBodyRows {
    private data class Entry(
        val parts: List<ChatMessagePart>,
        val prepared: PreparedMarkdown?,
        val body: MessageBodyPlan?,
        val wasLive: Boolean,
    )
    private val plansById = mutableMapOf<String, Entry>()

    fun update(
        messages: List<ChatMessage>,
        savedAnchor: String?,
        restoredPart: Int?,
        liveId: String?,
        latex: Boolean,
        enabled: Boolean,
        prepared: Map<String, PreparedMarkdown>,
        coldTail: Boolean,
        finishingIds: Set<String> = emptySet(),
    ): Map<String, MessageBodyPlan> {
        val ids = messages.mapTo(mutableSetOf()) { it.id }
        plansById.keys.retainAll(ids)
        return buildMap {
            for (message in messages) {
                if (message.role != ChatRole.Assistant) continue
                val anchorPart = restoredPart.takeIf { message.id == savedAnchor }
                // Legacy whole-message offsets refer to the original unsliced bubble.
                if (message.id == savedAnchor && anchorPart == null) continue
                val previous = plansById[message.id]
                val ready = prepared[message.id]
                val entry = when {
                    message.id == liveId || message.id in finishingIds || previous?.wasLive == true ->
                        Entry(message.parts, ready, null, true)
                    previous != null && previous.parts == message.parts && previous.prepared?.parts == ready?.parts -> previous
                    else -> Entry(
                        message.parts, ready,
                        if (enabled || anchorPart != null) {
                            historyBody(message, ready, latex, coldTail && message === messages.last(), anchorPart, enabled)
                        } else null,
                        false,
                    )
                }
                plansById[message.id] = entry
                if (entry.body != null) put(message.id, entry.body)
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
    // splitHistory 不进 remember 键：新会话首条回复结束时 prepared 从空变非空不能清空 wasLive 导致当场被劈行。
    val history = remember(sid, latex) { HistoryBodyRows() }
    val prepared = LocalPreparedMarkdownWindow.current
    val finishing = LocalFinishingReplies.current
    val liveId = messages.lastOrNull()?.id.takeIf { generating }
    val restoredPart = restoredSlices.firstOrNull()?.part
    val plans = remember(history, messages, liveId, finishing, savedAnchor, restoredPart, prepared, splitHistory, coldTail) {
        history.update(messages, savedAnchor, restoredPart, liveId, latex, splitHistory, prepared, coldTail, finishing)
    }
    val rows by remember(messages, restoredSlices, plans, savedAnchor) {
        derivedStateOf { messageReadRows(messages, savedAnchor, restoredSlices, plans) }
    }
    return rows
}

private fun historyBody(
    message: ChatMessage,
    prepared: PreparedMarkdown?,
    latex: Boolean,
    fromEnd: Boolean,
    anchorPart: Int?,
    splitMarkdown: Boolean,
): MessageBodyPlan? {
    val parts = prepared?.parts ?: message.parts.withInlineSearchCitations()
    val blocks = prepared?.blocks ?: parts.groupMessageParts()
    val visible = blocks.filter(MessagePartBlock::isVisibleAssistantBlock)
    val texts = visible.filterIsInstance<MessagePartBlock.ContentBlock>().filter { it.part is ChatMessagePart.Text }
    val manyBlocks = visible.size >= MinHistoryVisibleBlocks
    if (anchorPart == null && !manyBlocks && texts.sumOf { (it.part as ChatMessagePart.Text).content.length } < MinHistoryBodyChars) return null
    val pages = buildMap {
        for ((part, index) in texts.takeIf { splitMarkdown }.orEmpty()) {
            if (index == anchorPart) continue
            val text = (part as ChatMessagePart.Text).content
            val artifact = prepared?.artifact(index, text, latex) ?: MarkdownParseCache.get(text, latex) ?: continue
            if (artifact.blocks.isEmpty()) continue
            val groupSize = if (anchorPart != null || fromEnd) 1 else BodyBlocksPerFrame
            put(index, HistoryBodyPages(index, artifact.blocks.size, artifact.blockPrefixChars, artifact, fromEnd, groupSize))
        }
    }
    if (anchorPart == null && !manyBlocks && pages.isEmpty()) return null
    return MessageBodyPlan(visible.map { it.readPartIndex }, pages)
}

internal fun messageReadRows(
    messages: List<ChatMessage>,
    restoredAnchor: String?,
    restoredSlices: List<ReadBodySlice>,
    historyBodies: Map<String, MessageBodyPlan>,
): List<MessageReadRow> = buildList {
    messages.forEachIndexed { index, message ->
        val history = historyBodies[message.id]
        if (history == null) {
            add(MessageReadRow(index))
        } else {
            val restore = restoredSlices.takeIf { message.id == restoredAnchor }.orEmpty()
            add(MessageReadRow(index, ReadBodySlice(ReadSlice.Head, -1)))
            history.parts.forEachIndexed { ordinal, part ->
                val page = history.pages[part]
                val slices = when {
                    part == restore.firstOrNull()?.part -> restore
                    page != null -> page.slices()
                    else -> listOf(ReadBodySlice(ReadSlice.Part, part))
                }
                slices.forEachIndexed { i, slice ->
                    val gap = ordinal > 0 && i == 0 && slice.restore == null
                    add(MessageReadRow(index, slice.copy(partGap = gap), page))
                }
            }
            add(MessageReadRow(index, ReadBodySlice(ReadSlice.Tail, -1)))
        }
    }
}
