package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs

// 底部药丸横拖与松手吸附统一走同一 FIFO 通道，杜绝残留像素位移与 animateScrollToPage 互抢 PagerState 锁。
internal sealed interface TabsDragCommand {
    data class Drag(val pixels: Float) : TabsDragCommand
    data class Settle(val targetPage: Int) : TabsDragCommand
}

internal suspend fun consumeTabsDragCommands(
    pagerState: PagerState,
    commands: Channel<TabsDragCommand>,
    instantCut: () -> Boolean = { false },
    settleSpec: () -> AnimationSpec<Float> = { TabPagerScrollSpec },
) = coroutineScope {
    var settleJob: Job? = null
    for (first in commands) {
        var pendingDrag = 0f
        var pendingSettle: Int? = null
        when (first) {
            is TabsDragCommand.Drag -> pendingDrag += first.pixels
            is TabsDragCommand.Settle -> pendingSettle = first.targetPage
        }
        while (true) {
            val next = commands.tryReceive().getOrNull() ?: break
            when (next) {
                is TabsDragCommand.Drag -> {
                    pendingDrag += next.pixels
                    pendingSettle = null
                }
                is TabsDragCommand.Settle -> pendingSettle = next.targetPage
            }
        }
        if (pendingDrag != 0f || pendingSettle != null) {
            settleJob?.cancel()
            settleJob = null
        }
        if (pendingDrag != 0f) {
            try {
                pagerState.scroll { scrollBy(pendingDrag) }
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
            }
        }
        if (pendingSettle != null) {
            val target = pendingSettle
            settleJob = launch {
                try {
                    if (instantCut()) {
                        pagerState.scrollToPage(target)
                    } else {
                        pagerState.animateScrollToPage(target, animationSpec = settleSpec())
                    }
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
            }
        }
    }
}

// 落定判定阈值：Pager 落定后可能残留亚像素偏移，该量级不算「没归位」
private const val SettleOffsetEpsilon = 0.001f

// 全仓 HorizontalPager 点击切页统一动画规格（320ms 快出慢收，替代默认 stiffness=1500 过快切换）
internal const val TabPagerScrollMillis = 320
val TabPagerScrollSpec: AnimationSpec<Float> = StyleMotionTokens(MotionParadigm.Smooth).tweenSpec<Float>(
    durationMillis = TabPagerScrollMillis,
    easing = FastOutSlowInEasing,
)

// 翻页器与底部页签的同步闸（只判「谁有权回写页签」，不参与动画）：
// 只认手势造成的落定（拖拽结束记「待消化手势」，落定消费后才回写）；药丸点击作废悬挂手势，程序化翻页静默
@Stable
internal class SwipeTabSync {
    // 用户拖拽结束次数（含甩动开始）
    private var dragEnds = 0

    // 已消化的次数；药丸点击会直接把未消化的作废
    private var consumed = 0

    // 拖拽结束：记一次「即将落定的手势」
    fun onDragEnd() {
        dragEnds++
    }

    // 药丸被点击（或程序化翻页发起）：悬挂的手势标记作废
    fun invalidate() {
        consumed = dragEnds
    }

    // 落定时问一次：本次落定是否来自尚未消化的手势（是 ⇒ 消费并返回 true）
    fun consume(): Boolean {
        if (dragEnds <= consumed) return false
        consumed = dragEnds
        return true
    }
}

// 翻页器形态的页签内容分发（SettingsTabsPage 页签形态的唯一实现体）：
// pagerState 由骨架持有 = 唯一位置；本件只做药丸点击下发移动任务、拖拽起止记账、落定回写
@Composable
internal fun SwipeableTabsContent(
    pagerState: PagerState,
    tabs: List<String>,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    sync: SwipeTabSync,
    // 手指横拖开关（骨架按键盘是否在场给）：编辑态关掉横拖；点药丸不受影响
    userScrollEnabled: Boolean = true,
    content: @Composable ColumnScope.(Int) -> Unit,
) {
    // 回写发生在长命 effect 里，必须读最新值
    val latestSelected by rememberUpdatedState(selectedTab)
    val latestOnSelect by rememberUpdatedState(onTabSelect)
    val focusManager = LocalFocusManager.current
    val motion = LocalMioStyleKit.current.tokens.motion
    val reducedMotion = LocalReducedMotion.current
    val instantCut = reducedMotion || motion.paradigm == MotionParadigm.Instant
    val pageScrollSpec = motion.tweenSpec<Float>(
        durationMillis = TabPagerScrollMillis,
        easing = FastOutSlowInEasing,
        reducedMotion = reducedMotion,
    )

    // ① 药丸点击 → 作废悬挂手势 + 立刻清焦点（防屏外 beyondViewportPageCount 页残留焦点，退后台重进顶出键盘）+ 送页
    LaunchedEffect(pagerState, sync, selectedTab, instantCut) {
        sync.invalidate()
        val atRest = !pagerState.isScrollInProgress &&
            pagerState.currentPage == selectedTab &&
            abs(pagerState.currentPageOffsetFraction) < SettleOffsetEpsilon
        if (!atRest) {
            focusManager.clearFocus()
            if (instantCut) {
                pagerState.scrollToPage(selectedTab)
            } else {
                pagerState.animateScrollToPage(selectedTab, animationSpec = pageScrollSpec)
            }
        }
    }

    // ①b 手势横滑或拖药丸切离当前页 → 同样清焦点（drop(1) 不影响首帧自动聚焦）
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .drop(1)
            .collect { focusManager.clearFocus() }
    }

    // ② 拖拽结束 → 记一次手势
    LaunchedEffect(pagerState, sync) {
        pagerState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Stop, is DragInteraction.Cancel -> sync.onDragEnd()
                else -> Unit
            }
        }
    }

    // ③ 落定 → 只回写手势造成的落定，程序化翻页的过路落定静默
    LaunchedEffect(pagerState, sync) {
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }
            .collect { (settled, scrolling) ->
                // 甩动途中 settledPage 仍停在起始基线，等真正停稳再判
                if (scrolling || !sync.consume()) return@collect
                if (settled != latestSelected) latestOnSelect(settled)
            }
    }

    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        beyondViewportPageCount = 1,
        userScrollEnabled = userScrollEnabled,
    ) { page ->
        // 每页同款内层 Column：给 content 提供 ColumnScope（骨架无框，水平边距由页面内容自管）
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            content(page)
        }
    }
}
