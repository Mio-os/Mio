package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.mine.mio.core.model.ChatMessage
import kotlinx.coroutines.flow.first

internal const val PageRowBatchLimit = 32

internal data class PageRowWindow(val rows: List<MessageReadRow>, val pending: Boolean, val hasRemainingNewerRows: Boolean = false)

internal fun retainedRowRange(target: List<String>, shown: List<String>): IntRange? {
    val first = shown.firstOrNull()?.let(target::indexOf) ?: return null
    val end = first + shown.size
    return (first until end).takeIf { first >= 0 && end <= target.size && target.subList(first, end) == shown }
}

internal fun nextPageRowRange(current: IntRange, total: Int): IntRange {
    val first = (current.first - PageRowBatchLimit).coerceAtLeast(0)
    val left = PageRowBatchLimit - (current.first - first)
    return first..(current.last + left).coerceAtMost(total - 1)
}

internal fun pageRowsAligned(
    totalItemsCount: Int,
    visible: List<Pair<Int, Any>>,
    target: List<String>,
): Boolean = totalItemsCount == target.size &&
    visible.isNotEmpty() &&
    visible.all { (index, key) -> target.getOrNull(index) == key }

private fun LazyListLayoutInfo.isAlignedWith(target: List<String>): Boolean =
    totalItemsCount == target.size &&
        visibleItemsInfo.isNotEmpty() &&
        visibleItemsInfo.all { target.getOrNull(it.index) == it.key }

// A page already passed the gesture gate. Publish slices of its rows around the current seam,
// waiting for LazyColumn layout to align with each slice's keys before feeding the next slice.
@Composable
internal fun rememberPageRowWindow(
    wanted: List<MessageReadRow>,
    messages: List<ChatMessage>,
    state: LazyListState,
    newerCount: Int,
    fastForward: Boolean = false,
): PageRowWindow {
    val target = remember(wanted, messages) { wanted.map { it.key(messages) } }
    var shown by remember(state) { mutableStateOf(target) }
    var priorNewerCount by remember(state) { mutableStateOf(newerCount) }
    var awaitingLayout by remember(state, target) { mutableStateOf(false) }
    val retained = remember(target, shown) { retainedRowRange(target, shown) }
    val staged = retained?.takeIf {
        awaitingLayout || it.first > 0 || priorNewerCount > 0 || target.size - it.count() > PageRowBatchLimit
    }
    LaunchedEffect(state, target, newerCount, fastForward) {
        ChatScrollProbe.ev("pageWin start") {
            "staged=$staged tgt=${target.size} shown=${shown.size} newer=$newerCount ff=$fastForward await=$awaitingLayout"
        }
        if (staged == null) {
            shown = target
            awaitingLayout = false
            priorNewerCount = newerCount
            return@LaunchedEffect
        }
        if (fastForward) {
            awaitingLayout = true
            shown = target
            if (target.isNotEmpty()) {
                snapshotFlow { state.layoutInfo }.first { it.isAlignedWith(target) }
            }
            awaitingLayout = false
            priorNewerCount = newerCount
            ChatScrollProbe.ev("pageWin ffDone") { "tgt=${target.size}" }
            return@LaunchedEffect
        }
        var current: IntRange = staged
        while (current != target.indices) {
            withFrameNanos { }
            val next = nextPageRowRange(current, target.size)
            val keys = target.subList(next.first, next.last + 1)
            awaitingLayout = true
            shown = keys
            snapshotFlow { state.layoutInfo }.first { it.isAlignedWith(keys) }
            ChatScrollProbe.ev("page rows anchored") {
                val first = state.layoutInfo.visibleItemsInfo.firstOrNull()?.key?.toString()?.substringBefore("#read-")?.takeLast(6)
                "added=${next.count() - current.count()} first=$first"
            }
            current = next
        }
        awaitingLayout = false
        priorNewerCount = newerCount
        ChatScrollProbe.ev("pageWin done") { "tgt=${target.size} newer=$newerCount" }
    }
    return when {
        staged == null -> PageRowWindow(wanted, awaitingLayout)
        fastForward -> PageRowWindow(wanted, pending = awaitingLayout || staged != target.indices)
        staged == target.indices -> PageRowWindow(wanted, awaitingLayout)
        else -> PageRowWindow(wanted.subList(staged.first, staged.last + 1), true, staged.last < target.lastIndex)
    }
}
