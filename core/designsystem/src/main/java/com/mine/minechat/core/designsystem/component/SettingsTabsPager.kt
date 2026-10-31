package com.mine.minechat.core.designsystem.component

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
import kotlin.math.abs

/** 落定判定阈值：Pager 内部按整像素累积滚动量，落定后可能残留亚像素偏移；该量级不算「没归位」。 */
private const val SettleOffsetEpsilon = 0.001f

/**
 * 翻页器与底部页签的**同步闸**（只判「谁有权回写页签」，不参与任何动画）。
 *
 * Pager 的 `animateScrollToPage` 走 `ScrollableState.scroll(MutatePriority.Default)`——**新一击会拦腰
 * 取消上一击**。取消与重启之间 `isScrollInProgress` 会短暂回落、`settledPage`（`derivedStateOf`：
 * 滚动中读基线快照、停止后才读 `currentPage`）随之抖一次。旧实现把「落定页 ≠ 目标页」当作
 * 「这一击没生效」回写成页签，于是**过路落定被误认成用户意图**，反过来改掉点击意图、重启翻页动画
 * ——连点时药丸反向弹一次、页面被拽回，即用户报的「卡手」。
 *
 * 修法 = **只认手势造成的落定**：拖拽结束（含拖气泡）记一次「待消化手势」，落定时消费掉才回写；
 * 药丸点击则把悬挂的手势标记作废（程序化翻页的过路落定一律静默）。
 *
 * ⚠ 2026-10-30 起本闸只管**语义态**（`selectedTab`）：指示器早就直接读位置了，
 * 视觉上不再存在「等落定才动」——闸的作用只剩「别让过路落定反转用户点击」。
 */
@Stable
internal class SwipeTabSync {
    /** 用户拖拽结束次数（含甩动开始：落定要等物理动画跑完）。 */
    private var dragEnds = 0

    /** 已被消化的次数；**药丸点击会直接把未消化的作废**。 */
    private var consumed = 0

    /** 拖拽结束：记一次「即将落定的手势」。 */
    fun onDragEnd() {
        dragEnds++
    }

    /** 药丸被点击（或程序化翻页发起）：此前悬挂的手势标记作废，其落定不得再回写页签。 */
    fun invalidate() {
        consumed = dragEnds
    }

    /** 落定时问一次：本次落定是否来自尚未消化的手势（是 ⇒ 消费并返回 true）。 */
    fun consume(): Boolean {
        if (dragEnds <= consumed) return false
        consumed = dragEnds
        return true
    }
}

/**
 * 翻页器形态的页签内容分发（[SettingsTabsPage] 页签形态的**唯一**实现体，无开关、无第二分支）。
 *
 * `HorizontalPager` 的 `pagerState` **由骨架持有**——它就是「唯一位置」的存储
 * （`currentPage + currentPageOffsetFraction`）：内容按它排布、底部药丸也读它，
 * 两边同源，所以不存在「谁先谁后」。
 *
 * 本件只做三件事：
 * 1. 药丸点击（`selectedTab` 先变）→ `animateScrollToPage`：**给同一个位置下达移动任务**；
 * 2. 拖拽起止 → 记进 [SwipeTabSync]（内容拖动与气泡拖动同一条路）；
 * 3. 落定 → 只回写手势造成的落定，程序化翻页的过路落定静默。
 *
 * 气泡横拖本体的手势不在这里（它在骨架里以 `Modifier.scrollable(pagerState)` 挂在药丸上）。
 */
@Composable
internal fun SwipeableTabsContent(
    pagerState: PagerState,
    tabs: List<String>,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    pageSidePadding: Modifier,
    sync: SwipeTabSync,
    /**
     * 手指横拖开关（骨架按「键盘是否在场」给）：编辑态关掉横拖，把框内竖滚让给输入框。
     * **点药丸不受影响**——编辑中仍可点着换页（程序化翻页与手势闸无关）。
     */
    userScrollEnabled: Boolean = true,
    content: @Composable ColumnScope.(Int) -> Unit,
) {
    // 回写发生在长命 effect 里，必须读最新值：直接闭包捕获会永远拿到首次组合那一份。
    val latestSelected by rememberUpdatedState(selectedTab)
    val latestOnSelect by rememberUpdatedState(onTabSelect)

    // ① 药丸点击（selectedTab 先变）→ 作废悬挂手势 + 把位置送过去。
    //    已在正位就别动：零距离动画会白翻一次 isScrollInProgress，正是旧版「点了像没动」的抖动源。
    LaunchedEffect(pagerState, sync, selectedTab) {
        sync.invalidate()
        val atRest = !pagerState.isScrollInProgress &&
            pagerState.currentPage == selectedTab &&
            abs(pagerState.currentPageOffsetFraction) < SettleOffsetEpsilon
        if (!atRest) pagerState.animateScrollToPage(selectedTab)
    }

    // ② 拖拽结束 → 记一次手势（甩动的落定要等物理动画跑完，故不在此刻回写）
    LaunchedEffect(pagerState, sync) {
        pagerState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Stop, is DragInteraction.Cancel -> sync.onDragEnd()
                else -> Unit
            }
        }
    }

    // ③ 落定 → **只回写手势造成的落定**；程序化翻页的过路落定静默消化，绝不反转用户刚点的意图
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
        // 每页同款内层 Column：页边距随页滑（纸语义）+ 给 content 提供 ColumnScope（weight 照旧求值）
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(pageSidePadding),
        ) {
            content(page)
        }
    }
}
