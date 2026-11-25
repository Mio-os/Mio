package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import com.mine.mio.core.model.log.ProbeGate

private data class FollowFrame(
    val layout: LazyListLayoutInfo,
    val padding: Float,
    val foreground: Boolean,
    val newer: Boolean,
    val pendingRows: Boolean,
    val pendingTail: Boolean,
    val touching: Boolean,
    val scrolling: Boolean,
    val canFollow: Boolean,
    val mode: FollowMode,
    val requested: Boolean,
    val home: Boolean,
    val writers: Int,
    val expanding: Boolean,
)

// Observe permission as well as geometry. Finishing a layout batch, releasing a gesture or
// explicitly returning to the tail must retry even when there is no further text token.
@Composable
internal fun MessageFollowEffect(scroll: MessageScrollController, probeSlot: Int) {
    val list = scroll.list
    val follow = scroll.follow
    LaunchedEffect(scroll) {
        var previousCount = 0
        var previousViewport = -1
        var previousPadding = -1f
        var wasScrolling = false
        snapshotFlow {
            FollowFrame(list.layoutInfo, scroll.bottomPadding, scroll.foreground, scroll.hasNewer,
                scroll.rowsPending, scroll.pendingTail, scroll.touch.touching, list.isScrollInProgress,
                scroll.canFollow, follow.mode, scroll.requestedBottom, follow.protectsHomeRead, follow.visibleWriters,
                scroll.expanding)
        }.collect { frame ->
            scroll.stopped()
            if (!frame.foreground) return@collect
            if (frame.newer) {
                if (!frame.requested) follow.startDetached()
                return@collect
            }
            if (frame.pendingRows) return@collect
            val layout = frame.layout
            val overhang = layout.lastItemOverhangPx(frame.padding) ?: return@collect
            val oldCount = previousCount
            val sameViewport = layout.viewportSize.height == previousViewport && frame.padding == previousPadding
            previousCount = layout.totalItemsCount
            previousViewport = layout.viewportSize.height
            previousPadding = frame.padding
            if (follow.resolveReturn(overhang)) return@collect
            if (wasScrolling && !frame.scrolling) RichPerfProbe.flush("滚动停")
            wasScrolling = frame.scrolling
            if (ProbeGate.ON) ChatScrollProbe.pass(probeSlot, list.firstVisibleItemIndex,
                list.firstVisibleItemScrollOffset, layout.visibleItemsInfo.firstOrNull()?.offset ?: 0,
                overhang, frame.touching, frame.scrolling, follow.isFollowing,
                layout.visibleItemsInfo.size, layout.visibleItemsInfo.sumOf { it.size })
            if (frame.home && frame.pendingTail) return@collect
            if (frame.home && follow.isFollowing && overhang > 0.5f) {
                val appendedOne = oldCount > 0 && layout.totalItemsCount == oldCount + 1 &&
                    layout.visibleItemsInfo.last().index >= oldCount - 1
                val burst = frame.writers > 0 || overhang.isFinite() &&
                    overhang >= (layout.viewportEndOffset - frame.padding) / 2 && oldCount > 0 &&
                    sameViewport && !frame.touching && !frame.scrolling
                if (burst || !overhang.isFinite() && !appendedOne) follow.holdRead()
            }
            if (!frame.expanding && !frame.touching && !scroll.userScrolling) follow.onLayout(overhang)
            // No generation timer and no per-content whitelist: only the current intent decides.
            if (scroll.canFollow) scroll.maintainTail()
        }
    }
}
