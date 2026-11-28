package com.mine.mio.feature.chat.message

import com.mine.mio.core.contentui.diagnostics.RichPerfProbe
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
    val recoveringHome: Boolean,
    val touching: Boolean,
    val scrolling: Boolean,
    val canFollow: Boolean,
    val mode: FollowMode,
    val requested: Boolean,
    val expanding: Boolean,
)

// Permission changes wake the same controller even when no new layout or token arrives.
@Composable
internal fun MessageFollowEffect(scroll: MessageScrollController, probeSlot: Int) {
    val list = scroll.list
    val follow = scroll.follow
    LaunchedEffect(scroll) {
        var wasScrolling = false
        snapshotFlow {
            FollowFrame(list.layoutInfo, scroll.bottomPadding, scroll.foreground, scroll.hasNewer,
                scroll.rowsPending, scroll.recoveringHome, scroll.touch.touching, list.isScrollInProgress,
                scroll.canFollow, follow.mode, scroll.requestedBottom, scroll.expanding)
        }.collect { frame ->
            if (!frame.foreground) return@collect
            if (frame.newer) {
                ChatScrollProbe.ev("followHold", slot = probeSlot) {
                    "newer=true req=${frame.requested} mode=${frame.mode} uScr=${scroll.userScrolling} prog=${frame.scrolling} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset} tot=${frame.layout.totalItemsCount}"
                }
                if (!frame.requested) follow.startDetached()
                return@collect
            }
            if (frame.pendingRows || frame.recoveringHome) {
                ChatScrollProbe.ev("followHold", slot = probeSlot) {
                    "pend=${frame.pendingRows} rec=${frame.recoveringHome} req=${frame.requested} mode=${frame.mode} uScr=${scroll.userScrolling} prog=${frame.scrolling} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset} tot=${frame.layout.totalItemsCount}"
                }
                return@collect
            }
            val layout = frame.layout
            val overhang = layout.lastItemOverhangPx(frame.padding) ?: return@collect
            // Resolve from the actual delivered geometry, once, after the saved source has
            // arrived. Neither publication delay nor text size guesses establish its origin.
            if (follow.resolveReturn(overhang)) return@collect
            if (wasScrolling && !frame.scrolling) RichPerfProbe.flush("滚动停")
            wasScrolling = frame.scrolling
            if (ProbeGate.ON) ChatScrollProbe.pass(probeSlot, list.firstVisibleItemIndex,
                list.firstVisibleItemScrollOffset, layout.visibleItemsInfo.firstOrNull()?.offset ?: 0,
                overhang, frame.touching, frame.scrolling, follow.isFollowing,
                layout.visibleItemsInfo.size, layout.visibleItemsInfo.sumOf { it.size },
                req = frame.requested, can = frame.canFollow, userScr = scroll.userScrolling, tot = layout.totalItemsCount)
            if (!frame.expanding && !frame.touching && !scroll.userScrolling) follow.onLayout(overhang)
            if (scroll.canFollow) scroll.maintainTail()
        }
    }
}
