package com.mine.mio.feature.chat.message

import com.mine.mio.core.contentui.diagnostics.RichPerfProbe
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import com.mine.mio.core.model.log.ProbeGate

private sealed interface FollowTick {
    data object ActiveScroll : FollowTick
    data object ActiveTouch : FollowTick
    data class Frame(
        val layout: LazyListLayoutInfo,
        val padding: Float,
        val foreground: Boolean,
        val newer: Boolean,
        val pendingRows: Boolean,
        val recoveringHome: Boolean,
        val touching: Boolean,
        val scrolling: Boolean,
        val canFollow: Boolean,
        val canMaintain: Boolean,
        val autoScroll: Boolean,
        val topStageActive: Boolean,
        val topStageScrolling: Boolean,
        val topStagePinned: Boolean,
        val mode: FollowMode,
        val requested: Boolean,
        val expanding: Boolean,
    ) : FollowTick
}

// Permission changes wake the same controller even when no new layout or token arrives.
@Composable
internal fun MessageFollowEffect(
    scroll: MessageScrollController,
    probeSlot: Int,
    anchorRowIndex: () -> Int = { -1 },
    peekMaxPx: Int = 0,
) {
    val list = scroll.list
    val follow = scroll.follow
    LaunchedEffect(scroll, peekMaxPx) {
        var wasScrolling = false
        snapshotFlow {
            val foreground = scroll.foreground
            val newer = scroll.hasNewer
            val pendingRows = scroll.rowsPending
            val recoveringHome = scroll.recoveringHome
            val touching = scroll.touch.touching
            val userScrolling = scroll.userScrolling
            val scrolling = list.isScrollInProgress
            val status = follow.status
            // 滑动或按住期间（且非 Home 待裁决 / 非探针取证）不订阅 list.layoutInfo，
            // 消除 120Hz 静态滑动期间每帧无意义唤醒与 FollowFrame 分配；停稳瞬间立刻恢复一次完整检查。
            if (!ProbeGate.scrollTraceOn && foreground && !newer && !pendingRows && !recoveringHome &&
                status != FollowStatus.RestoringHome && (touching || userScrolling || scrolling)
            ) {
                if (scrolling) FollowTick.ActiveScroll else FollowTick.ActiveTouch
            } else {
                FollowTick.Frame(
                    list.layoutInfo, scroll.bottomPadding, foreground, newer,
                    pendingRows, recoveringHome, touching, scrolling,
                    scroll.canFollow, scroll.canMaintain, scroll.autoScrollEnabled,
                    scroll.topStage.isActive, scroll.topStage.programmaticScrolling, scroll.topStage.pinned,
                    follow.mode, scroll.requestedBottom, scroll.expanding,
                )
            }
        }.collect { tick ->
            if (tick === FollowTick.ActiveScroll) {
                wasScrolling = true
                return@collect
            }
            if (tick === FollowTick.ActiveTouch) {
                return@collect
            }
            val frame = tick as FollowTick.Frame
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
            if (ProbeGate.scrollTraceOn) ChatScrollProbe.pass(probeSlot, list.firstVisibleItemIndex,
                list.firstVisibleItemScrollOffset, layout.visibleItemsInfo.firstOrNull()?.offset ?: 0,
                overhang, frame.touching, frame.scrolling, follow.isFollowing,
                layout.visibleItemsInfo.size, layout.visibleItemsInfo.sumOf { it.size },
                req = frame.requested, can = frame.canFollow, userScr = scroll.userScrolling, tot = layout.totalItemsCount)
            // 先按最新布局刷新置顶末行 minHeight；若键盘收起或高度收缩把锚点挤偏顶线，立刻按回精确顶线。
            if (frame.topStageActive) {
                val anchorIdx = anchorRowIndex()
                val recenterOffset = scroll.topStage.onLayout(layout, frame.padding, anchorIdx, peekMaxPx)
                if (recenterOffset != null && anchorIdx >= 0 &&
                    !frame.expanding && !frame.touching && !scroll.userScrolling && !frame.scrolling
                ) {
                    list.requestScrollToItem(anchorIdx, recenterOffset)
                    return@collect
                }
            }
            val stageHolding = scroll.topStage.holdsTailInStage(layout, frame.padding)
            if (!frame.expanding && !frame.touching && !scroll.userScrolling && !stageHolding) {
                if (scroll.autoScrollEnabled) follow.onLayout(overhang)
            }
            if (scroll.canMaintain && (scroll.requestedBottom || !stageHolding)) {
                scroll.maintainTail()
            }
        }
    }
}
