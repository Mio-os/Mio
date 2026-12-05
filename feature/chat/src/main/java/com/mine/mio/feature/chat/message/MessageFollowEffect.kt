package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import com.mine.mio.core.contentui.diagnostics.RichPerfProbe
import com.mine.mio.core.model.log.ProbeGate

private sealed interface FollowTick {
    data object ActiveScroll : FollowTick
    data object ActiveTouch : FollowTick
    data class Blocked(val reason: ScrollBlockReason, val requested: Boolean, val mode: FollowMode) : FollowTick
    data class Ready(
        val layout: LazyListLayoutInfo,
        val padding: Float,
        val phase: ScrollPhase,
        val scrolling: Boolean,
        val autoScroll: Boolean,
        val topStageActive: Boolean,
        val topStagePinned: Boolean,
        val mode: FollowMode,
        val requested: Boolean,
    ) : FollowTick
}

// 单一状态机驱动的跟随副作用：消费 scroll.phase（ScrollPhase）。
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
            val phase = scroll.phase
            val scrolling = list.isScrollInProgress
            if (phase is ScrollPhase.Blocked) {
                FollowTick.Blocked(phase.reason, scroll.requestedBottom, follow.mode)
            } else if (!ProbeGate.scrollTraceOn && (phase === ScrollPhase.UserDragging || scrolling)) {
                if (scrolling) FollowTick.ActiveScroll else FollowTick.ActiveTouch
            } else {
                FollowTick.Ready(
                    layout = list.layoutInfo,
                    padding = scroll.bottomPadding,
                    phase = phase,
                    scrolling = scrolling,
                    autoScroll = scroll.autoScrollEnabled,
                    topStageActive = scroll.topStage.isActive,
                    topStagePinned = scroll.topStage.pinned,
                    mode = follow.mode,
                    requested = scroll.requestedBottom,
                )
            }
        }.collect { tick ->
            when (tick) {
                FollowTick.ActiveScroll -> {
                    wasScrolling = true
                    return@collect
                }
                FollowTick.ActiveTouch -> return@collect
                is FollowTick.Blocked -> {
                    if (tick.reason == ScrollBlockReason.NewerPages && !tick.requested) {
                        follow.startDetached()
                    }
                    return@collect
                }
                is FollowTick.Ready -> {
                    val layout = tick.layout
                    val overhang = layout.lastItemOverhangPx(tick.padding) ?: return@collect
                    if (wasScrolling && !tick.scrolling) RichPerfProbe.flush("滚动停")
                    wasScrolling = tick.scrolling
                    val dragging = tick.phase === ScrollPhase.UserDragging
                    val pinning = tick.phase === ScrollPhase.Pinning
                    if (ProbeGate.scrollTraceOn) ChatScrollProbe.pass(
                        probeSlot, list.firstVisibleItemIndex,
                        list.firstVisibleItemScrollOffset, layout.visibleItemsInfo.firstOrNull()?.offset ?: 0,
                        overhang, scroll.touch.touching, tick.scrolling, follow.isFollowing,
                        layout.visibleItemsInfo.size, layout.visibleItemsInfo.sumOf { it.size },
                        req = tick.requested, can = tick.phase === ScrollPhase.Following,
                        userScr = scroll.userScrolling, tot = layout.totalItemsCount,
                    )
                    // 可选置顶舞台几何同步（仅开关开启且处于置顶期才进入）。
                    if (tick.topStageActive) {
                        val anchorIdx = anchorRowIndex()
                        val recenterOffset = scroll.topStage.onLayout(layout, tick.padding, anchorIdx, peekMaxPx)
                        if (recenterOffset != null && anchorIdx >= 0 && !dragging && !pinning && !tick.scrolling) {
                            list.requestScrollToItem(anchorIdx, recenterOffset)
                            return@collect
                        }
                    }
                    val stageHolding = tick.topStageActive && scroll.topStage.holdsTailInStage(layout, tick.padding)
                    if (!dragging && !pinning && !stageHolding && tick.autoScroll) {
                        follow.onLayout(overhang)
                    }
                    if (scroll.canMaintain && (tick.requested || !stageHolding)) {
                        scroll.maintainTail()
                    }
                }
            }
        }
    }
}
