package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal val FollowBandDp = 24.dp
internal val AttachBandDp = 12.dp
private const val BottomTolerancePx = 8

/** Yield to a competing scroll without swallowing cancellation of the owning effect. */
internal suspend fun LazyListState.scrollOrYield(block: suspend LazyListState.() -> Unit) {
    try { block() } catch (cancelled: CancellationException) {
        if (!currentCoroutineContext().isActive) throw cancelled
    }
}

internal fun LazyListLayoutInfo.lastItemOverhangPx(bottomPaddingPx: Float): Float? {
    val last = visibleItemsInfo.lastOrNull() ?: return null
    if (last.index != totalItemsCount - 1) return Float.POSITIVE_INFINITY
    return last.offset + last.size - (viewportEndOffset - bottomPaddingPx)
}

internal fun LazyListLayoutInfo.isAtBottom(bottomPaddingPx: Float): Boolean =
    lastItemOverhangPx(bottomPaddingPx)?.let { it <= BottomTolerancePx } == true
