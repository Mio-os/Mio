package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.parts.groupMessageParts
import com.mine.mio.feature.chat.message.parts.readPartIndex
import com.mine.mio.feature.chat.message.parts.richtext.BodyBlocksPerFrame
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.feature.chat.message.parts.richtext.PreparedMarkdown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.mine.mio.core.contentui.render.bodyPageEnd
import com.mine.mio.feature.chat.message.parts.richtext.bodyPageStart

internal enum class ReadSlice { Head, Part, Body, Tail, LoadBefore, LoadAfter }

internal data class ReadBodySlice(
    val section: ReadSlice,
    val part: Int,
    val range: IntRange = IntRange.EMPTY,
    val restore: SavedBodyBlock? = null,
    val beforeAnchor: Boolean = false,
    val partGap: Boolean = false,
    val artifact: MarkdownArtifact? = null,
) {
    fun key(messageId: String): String = "$messageId#read-${section.name}-$part-${range.first}"
}

// 按块重量分组切行：表格、折叠块及含嵌套容器的列表/引用独占 1 行，普通短段继续按 groupSize 合并打包。
internal fun bodyRowRanges(
    range: IntRange,
    groupSize: Int = BodyBlocksPerFrame,
    blocks: List<DocumentBlock>? = null,
): List<IntRange> {
    if (range.isEmpty()) return emptyList()
    if (groupSize <= 1 || blocks == null) {
        return (range.first..range.last step groupSize.coerceAtLeast(1)).map { start ->
            start..(start + groupSize.coerceAtLeast(1) - 1).coerceAtMost(range.last)
        }
    }
    val out = ArrayList<IntRange>()
    var runStart = -1
    var runCount = 0
    fun flush(endInclusive: Int) {
        if (runStart >= 0) {
            out += runStart..endInclusive
            runStart = -1
            runCount = 0
        }
    }
    for (i in range) {
        val block = blocks.getOrNull(i)
        if (block != null && isHeavyTopBlock(block)) {
            flush(i - 1)
            out += i..i
        } else {
            if (runStart < 0) runStart = i
            runCount++
            if (runCount >= groupSize) flush(i)
        }
    }
    flush(range.last)
    return out
}

internal fun isHeavyTopBlock(block: DocumentBlock): Boolean = when (block) {
    is DocumentBlock.Table, is DocumentBlock.Details, is DocumentBlock.MathBlock -> true
    is DocumentBlock.ListBlock -> block.items.size >= 8 || block.items.any { item -> item.blocks.any(::containsNestedContainer) }
    is DocumentBlock.Blockquote -> block.children.any(::containsNestedContainer)
    is DocumentBlock.StyledContainer -> block.children.any(::containsNestedContainer)
    else -> false
}

private fun containsNestedContainer(block: DocumentBlock): Boolean = when (block) {
    is DocumentBlock.Table, is DocumentBlock.CodeFence, is DocumentBlock.Details, is DocumentBlock.Blockquote -> true
    is DocumentBlock.ListBlock -> block.items.any { item -> item.blocks.any(::containsNestedContainer) }
    is DocumentBlock.StyledContainer -> block.children.any(::containsNestedContainer)
    else -> false
}

@Composable
internal fun rememberRestoredBodyPages(
    sid: String,
    saved: SavedBodyBlock?,
    message: ChatMessage?,
    ready: PreparedMarkdown?,
    config: MessageDisplayConfig,
): RestoredBodyPages? = remember(sid) {
    if (message?.role != ChatRole.Assistant || saved == null) return@remember null
    val parts = ready?.parts ?: message.parts
    val body = parts.getOrNull(saved.part) as? ChatMessagePart.Text
    val artifact = ready?.artifacts?.get(saved.part) ?: body?.let { MarkdownParseCache.get(it.content, config.latexEnabled) }
    when {
        saved.ordinal == -1 && (body == null || !config.markdownEnabled) &&
            (ready?.blocks ?: parts.groupMessageParts()).any { it.readPartIndex == saved.part } ->
            RestoredBodyPages(saved, 0, IntArray(0))
        config.markdownEnabled && artifact != null && saved.ordinal in artifact.blocks.indices ->
            RestoredBodyPages(saved, artifact.blocks.size, artifact.blockPrefixChars, artifact)
        else -> null
    }
}

// Each loaded group is a stable lazy item, so prepending a body page leaves its neighbours in place.
internal class RestoredBodyPages(
    val block: SavedBodyBlock,
    private val total: Int,
    private val prefix: IntArray,
    private val artifact: MarkdownArtifact? = null,
) {
    private val anchor = block.ordinal
    private val paged = prefix.isNotEmpty()
    private data class Batch(val boundary: Int, val groups: Deferred<List<IntRange>>)
    private val batches = mutableMapOf<Boolean, Batch>()
    private var warmOrder: Job? = null
    var loading by mutableStateOf(false)
        private set
    private var before by mutableStateOf(
        bodyRowRanges((if (paged) bodyPageStart(prefix, anchor) else 0) until anchor, groupSize = 1),
    )
    private var after by mutableStateOf(
        bodyRowRanges(anchor + 1 until if (paged) bodyPageEnd(prefix, anchor + 1) else total, groupSize = 1),
    )

    val remainingBefore: Int get() = before.firstOrNull()?.first ?: anchor
    val remainingAfter: Int get() = total - (after.lastOrNull()?.last ?: anchor) - 1

    fun slices(): List<ReadBodySlice> = buildList {
        if (anchor < 0) {
            add(ReadBodySlice(ReadSlice.Part, block.part, restore = block))
            return@buildList
        }
        if (remainingBefore > 0) add(ReadBodySlice(ReadSlice.LoadBefore, block.part))
        before.forEach { add(ReadBodySlice(ReadSlice.Body, block.part, it, beforeAnchor = true, artifact = artifact)) }
        add(ReadBodySlice(ReadSlice.Body, block.part, anchor..anchor, restore = block, artifact = artifact))
        after.forEach { add(ReadBodySlice(ReadSlice.Body, block.part, it, artifact = artifact)) }
        if (remainingAfter > 0) add(ReadBodySlice(ReadSlice.LoadAfter, block.part))
    }

    fun availableRange(earlier: Boolean, boundary: Int): IntRange = if (earlier) {
        bodyPageStart(prefix, boundary) until boundary
    } else {
        boundary until bodyPageEnd(prefix, boundary)
    }

    fun attach(earlier: Boolean, range: IntRange) {
        if (earlier) before = listOf(range) + before else after = after + listOf(range)
    }

    private fun prepare(scope: CoroutineScope, earlier: Boolean): Deferred<List<IntRange>>? {
        if (!paged || (if (earlier) remainingBefore == 0 else remainingAfter == 0)) return null
        val boundary = if (earlier) remainingBefore else total - remainingAfter
        val cached = batches[earlier]
        if (cached?.boundary == boundary) return cached.groups
        cached?.groups?.cancel()
        val groups = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            bodyRowRanges(availableRange(earlier, boundary), groupSize = 1)
        }
        batches[earlier] = Batch(boundary, groups)
        return groups
    }

    fun warm(scope: CoroutineScope, earlier: Boolean) {
        if (loading) return
        val first = prepare(scope, earlier)
        val second = prepare(scope, !earlier)
        warmOrder?.cancel()
        warmOrder = scope.launch {
            first?.await()
            second?.start()
        }
    }

    fun request(scope: CoroutineScope, earlier: Boolean) {
        if (loading) return
        val page = prepare(scope, earlier) ?: return
        loading = true
        scope.launch {
            try {
                val groups = page.await()
                for (group in if (earlier) groups.asReversed() else groups) {
                    withFrameNanos { }
                    attach(earlier, group)
                }
            } finally {
                batches.remove(earlier)
                loading = false
            }
        }
    }
}
