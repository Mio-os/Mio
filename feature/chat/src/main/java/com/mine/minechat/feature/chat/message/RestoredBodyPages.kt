package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mine.minechat.feature.chat.message.parts.richtext.bodyPageEnd
import com.mine.minechat.feature.chat.message.parts.richtext.bodyPageStart

internal enum class ReadSlice { Head, Body, Tail, LoadBefore, LoadAfter }

internal data class ReadBodySlice(
    val section: ReadSlice,
    val block: SavedBodyBlock,
    val range: IntRange = IntRange.EMPTY,
) {
    fun key(messageId: String): String = "$messageId#read-${section.name}-${range.first}"
}

// Each loaded group is a stable lazy item, so prepending a body page leaves its neighbours in place.
internal class RestoredBodyPages(
    val block: SavedBodyBlock,
    private val total: Int,
    private val prefix: IntArray,
) {
    private val anchor = block.ordinal
    private val paged = prefix.isNotEmpty()
    private var before by mutableStateOf(
        (if (paged) bodyPageStart(prefix, anchor) else 0).let { if (it < anchor) listOf(it until anchor) else emptyList() },
    )
    private var after by mutableStateOf(
        (if (paged) bodyPageEnd(prefix, anchor + 1) else total).let {
            if (anchor + 1 < it) listOf(anchor + 1 until it) else emptyList()
        },
    )

    val remainingBefore: Int get() = before.firstOrNull()?.first ?: anchor
    val remainingAfter: Int get() = total - (after.lastOrNull()?.last ?: anchor) - 1

    fun slices(): List<ReadBodySlice> = buildList {
        add(ReadBodySlice(ReadSlice.Head, block))
        if (remainingBefore > 0) add(ReadBodySlice(ReadSlice.LoadBefore, block))
        before.forEach { add(ReadBodySlice(ReadSlice.Body, block, it)) }
        add(ReadBodySlice(ReadSlice.Body, block, anchor..anchor))
        after.forEach { add(ReadBodySlice(ReadSlice.Body, block, it)) }
        if (remainingAfter > 0) add(ReadBodySlice(ReadSlice.LoadAfter, block))
        add(ReadBodySlice(ReadSlice.Tail, block))
    }

    fun load(earlier: Boolean) {
        if (earlier) {
            val until = remainingBefore
            if (until > 0) before = listOf(bodyPageStart(prefix, until) until until) + before
        } else {
            val start = total - remainingAfter
            if (start < total) after = after + listOf(start until bodyPageEnd(prefix, start))
        }
    }
}
