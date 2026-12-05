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

// 单一状态机驱动的跟随副作用：直接消费 scroll.phase（ScrollPhase），不再重复拼接 8 把布尔锁。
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
            val status = follow.status
            if (phase is ScrollPhase.Blocked) {
                FollowTick.Blocked(phase.reason, scroll.requestedBottom, follow.mode)
            } else if (!ProbeGate.scrollTraceOn && status != FollowStatus.RestoringHome &&
                (phase === ScrollPhase.UserDragging || scrolling)
            ) {
                // 滑动或按住期间（且非 Home 待裁决 / 非探针取证）不订阅 list.layoutInfo，
                // 消除 120Hz 静态滑动期间每帧无意义唤醒与对象分配；停稳瞬间立刻恢复一次完整检查。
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
                    when (tick.reason) {
                        ScrollBlockReason.Background -> return@collect
                        ScrollBlockReason.NewerPages -> {
                            ChatScrollProbe.ev("followHold", slot = probeSlot) {
                                "reason=NewerPages req=${tick.requested} mode=${tick.mode} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
                            }
                            if (!tick.requested) follow.startDetached()
                            return@collect
                        }
                        ScrollBlockReason.PendingRows, ScrollBlockReason.HomeRecovery -> {
                            ChatScrollProbe.ev("followHold", slot = probeSlot) {
                                "reason=${tick.reason} req=${tick.requested} mode=${tick.mode} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
                            }
                            return@collect
                        }
                    }
                }
                is FollowTick.Ready -> {
                    val layout = tick.layout
                    val overhang = layout.lastItemOverhangPx(tick.padding) ?: return@collect
                    // Home 返回后以首帧真实几何裁决一次（保留阅读位或复跟），绝不靠猜高度。
                    if (follow.resolveReturn(overhang)) return@collect
                    if (wasScrolling && !tick.scrolling) RichPerfProbe.flush("滚动停")
                    wasScrolling = tick.scrolling
                    val dragging = tick.phase === ScrollPhase.UserDragging
                    val transitioning = tick.phase === ScrollPhase.Transitioning
                    if (ProbeGate.scrollTraceOn) ChatScrollProbe.pass(
                        probeSlot, list.firstVisibleItemIndex,
                        list.firstVisibleItemScrollOffset, layout.visibleItemsInfo.firstOrNull()?.offset ?: 0,
                        overhang, scroll.touch.touching, tick.scrolling, follow.isFollowing,
                        layout.visibleItemsInfo.size, layout.visibleItemsInfo.sumOf { it.size },
                        req = tick.requested, can = tick.phase === ScrollPhase.Following,
                        userScr = scroll.userScrolling, tot = layout.totalItemsCount,
                    )
                    // 置顶舞台几何同步：键盘收起或高度收缩把锚点挤偏顶线时，立刻按回精确顶线。
                    if (tick.topStageActive) {
                        val anchorIdx = anchorRowIndex()
                        val recenterOffset = scroll.topStage.onLayout(layout, tick.padding, anchorIdx, peekMaxPx)
                        if (recenterOffset != null && anchorIdx >= 0 && !dragging && !transitioning && !tick.scrolling) {
                            list.requestScrollToItem(anchorIdx, recenterOffset)
                            return@collect
                        }
                    }
                    val stageHolding = scroll.topStage.holdsTailInStage(layout, tick.padding)
                    if (!dragging && !transitioning && !stageHolding && tick.autoScroll) {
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
