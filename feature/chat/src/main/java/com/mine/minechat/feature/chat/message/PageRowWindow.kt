package com.mine.minechat.feature.chat.message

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
import com.mine.minechat.core.model.ChatMessage
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val PageRowBatchLimit = 32

internal class PageRowMotion {
    var consumed = 0f
        private set

    fun record(delta: Float) { consumed += delta }
}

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

internal data class LaidPageRow(val key: Any, val index: Int, val offset: Int, val size: Int)

internal fun pageRowsStayedInPlace(
    before: List<LaidPageRow>,
    after: List<LaidPageRow>,
    target: List<String>,
    scroll: Int,
    viewportHeight: Int,
): Boolean {
    if (after.isEmpty() || after.any { target.getOrNull(it.index) != it.key }) return false
    val visible = before.filter { row ->
        row.offset + scroll < viewportHeight - 2 && row.offset + scroll + row.size > 2
    }
    if (visible.isEmpty()) return before.isEmpty() || scroll != 0
    return visible.all { previous ->
        after.any { it.key == previous.key && abs(it.offset - previous.offset - scroll) <= 2 }
    }
}

// A page already passed the gesture gate. Publish slices of its rows around the current seam,
// waiting for layout to preserve the old rows before making the next slice visible to LazyColumn.
@Composable
internal fun rememberPageRowWindow(
    wanted: List<MessageReadRow>,
    messages: List<ChatMessage>,
    state: LazyListState,
    motion: PageRowMotion,
    newerCount: Int,
): PageRowWindow {
    val target = remember(wanted, messages) { wanted.map { it.key(messages) } }
    var shown by remember(state) { mutableStateOf(target) }
    var priorNewerCount by remember(state) { mutableStateOf(newerCount) }
    var awaitingLayout by remember(state, target) { mutableStateOf(false) }
    val retained = remember(target, shown) { retainedRowRange(target, shown) }
    val staged = retained?.takeIf {
        awaitingLayout || it.first > 0 || priorNewerCount > 0 || target.size - it.count() > PageRowBatchLimit
    }
    LaunchedEffect(state, target, newerCount) {
        if (staged == null) {
            shown = target
            priorNewerCount = newerCount
            return@LaunchedEffect
        }
        var current: IntRange = staged
        while (current != target.indices) {
            withFrameNanos { }
            val before = state.layoutInfo.laidRows()
            val consumed = motion.consumed
            val next = nextPageRowRange(current, target.size)
            val keys = target.subList(next.first, next.last + 1)
            awaitingLayout = true
            shown = keys
            snapshotFlow { state.layoutInfo }.first { layout ->
                if (layout.totalItemsCount != keys.size) return@first false
                val height = layout.viewportEndOffset - layout.viewportStartOffset
                pageRowsStayedInPlace(before, layout.laidRows(), keys, (motion.consumed - consumed).roundToInt(), height)
            }
            ChatScrollProbe.ev("page rows anchored") {
                val first = before.firstOrNull()?.key?.toString()?.substringBefore("#read-")?.takeLast(6)
                "added=${next.count() - current.count()} first=$first"
            }
            current = next
        }
        awaitingLayout = false
        priorNewerCount = newerCount
    }
    return if (staged == null || staged == target.indices) PageRowWindow(wanted, awaitingLayout)
    else PageRowWindow(wanted.subList(staged.first, staged.last + 1), true, staged.last < target.lastIndex)
}

private fun LazyListLayoutInfo.laidRows(): List<LaidPageRow> =
    visibleItemsInfo.map { LaidPageRow(it.key, it.index, it.offset - viewportStartOffset, it.size) }
