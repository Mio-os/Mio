package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.feature.chat.message.parts.groupMessageParts
import com.mine.minechat.feature.chat.message.parts.readPartIndex
import com.mine.minechat.feature.chat.message.parts.richtext.BodyBlocksPerFrame
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownArtifact
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownParseCache
import com.mine.minechat.feature.chat.message.parts.richtext.PreparedMarkdown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.mine.minechat.feature.chat.message.parts.richtext.bodyPageEnd
import com.mine.minechat.feature.chat.message.parts.richtext.bodyPageStart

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

internal fun bodyRowRanges(range: IntRange, groupSize: Int = BodyBlocksPerFrame): List<IntRange> =
    (range.first..range.last step groupSize).map { start ->
        start..(start + groupSize - 1).coerceAtMost(range.last)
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
