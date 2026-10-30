package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
 * 翻页器与底部页签的**同步闸**。
 *
 * 骨架此处是**双向同步**（药丸 → Pager、Pager 落定 → 药丸），而 Pager 的
 * `animateScrollToPage` 走 `ScrollableState.scroll(MutatePriority.Default)`——**新一击会拦腰取消上一击**。
 * 取消与重启之间 `isScrollInProgress` 会短暂回落、`settledPage`（`derivedStateOf`：滚动中读基线快照、
 * 停止后才读 `currentPage`）随之抖一次。旧实现把「落定页 ≠ 目标页」当作「这一击没生效」回写成页签，
 * 于是**过路落定被误认成用户意图**，反过来改掉点击意图、重启翻页动画——连点时药丸反向弹一次、
 * 页面被拽回，即用户报的「卡手」（记忆页无 Pager，故不受影响）。
 *
 * 修法 = **只认手势造成的落定**：拖拽结束记一次「待消化手势」，落定时消费掉才回写；药丸点击则把
 * 悬挂的手势标记作废（程序化翻页的过路落定一律静默）。不靠浮点精确比较猜意图，故与取消时序无关。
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

    /**
     * **只读**查询：本次翻页是否由手势发起且尚未落定。
     *
     * 与 [consume] 的分工：本方法不改计数，供「拖动中要不要跟手」这类每帧判据用；
     * [consume] 只在落定时调一次、带副作用。两者共用同一对计数 ⇒ 永远同源。
     */
    fun hasPendingDrag(): Boolean = dragEnds > consumed

    /** 拖拽进行中标志（[DragInteraction.Start] 置位、[DragInteraction.Stop]/Cancel 落回）。 */
    var dragging: Boolean = false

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
 * 翻页器形态的页签内容分发（[SettingsTabsPage.swipeable] = true 的实现体）：
 * `HorizontalPager` 视口恒定 + 与 [selectedTab]（唯一事实源）双向对齐——药丸点击（selectedTab 先变）
 * → `animateScrollToPage` 动画翻页；横滑落定 → 经 [SwipeTabSync] 判定后回写页签。
 * 手势红线见 [SettingsTabsPage.swipeable] 的 KDoc；相邻页预组合（`beyondViewportPageCount = 1`）
 * 让首帧横拖零冷启动，设置页树小、代价可忽略。
 */
@Composable
internal fun SwipeableTabsContent(
    tabs: List<String>,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    pageSidePadding: Modifier,
    sync: SwipeTabSync,
    /**
     * 连续翻页进度（`currentPage + currentPageOffsetFraction`），供底部页签条实时跟随。
     *
     * **传 null = 当前不在翻页途中**（已停稳 / 点击程序化翻页完成），消费方应回退到离散通道。
     *
     * **为什么从内部往外抛而不是把 pagerState 提上去**：pagerState 一旦上提，
     * `rememberPagerState` 的归属就变了（重组生命周期、初值语义、saveable 全部要重验）；
     * 而消费方只要一个 Float。抛进度是**加法**，不动状态归属。
     *
     * ⚠ 它是**每帧**回调（拖动中随 offsetFraction 变化），实现方必须轻量——
     * 只允许写进 `MutableState`，禁止在其中触发重组外的副作用。
     */
    onProgress: ((Float?) -> Unit)? = null,
    content: @Composable ColumnScope.(Int) -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = selectedTab, pageCount = { tabs.size })
    // 回写发生在长命 effect 里，必须读最新值：直接闭包捕获会永远拿到首次组合那一份。
    val latestSelected by rememberUpdatedState(selectedTab)
    val latestOnSelect by rememberUpdatedState(onTabSelect)
    val latestOnProgress by rememberUpdatedState(onProgress)

    // ⓪ 连续进度外抛：拖动中 currentPage 仍是基线、offsetFraction 连续变化，
    //    两者相加才是「真实位置」。
    //
    //    **只在手势拖动时外抛，其余时刻一律 null**：点击药丸走的也是
    //    `animateScrollToPage`（同样让 offsetFraction 连续变化），若不加区分就会把
    //    「点击的程序化动画」也当成拖动 → 指示器变成线性平移、弹簧观感全失。
    //    判据用 `sync.hasPendingDrag()`（拖拽结束记一次、落定消费），与 ③ 的落定判定同源。
    LaunchedEffect(pagerState, sync) {
        snapshotFlow { pagerState.currentPage to pagerState.currentPageOffsetFraction }
            .collect { (page, fraction) ->
                val dragging = (sync.dragging || sync.hasPendingDrag()) && abs(fraction) >= SettleOffsetEpsilon
                latestOnProgress?.invoke(if (dragging) page + fraction else null)
            }
    }

    // ① 药丸点击（selectedTab 先变）→ 作废悬挂手势 + 翻页。
    //    已在正位就别动：零距离动画会白翻一次 isScrollInProgress，正是旧版「点了像没动」的抖动源。
    LaunchedEffect(pagerState, sync, selectedTab) {
        sync.invalidate()
        val atRest = !pagerState.isScrollInProgress &&
            pagerState.currentPage == selectedTab &&
            abs(pagerState.currentPageOffsetFraction) < SettleOffsetEpsilon
        if (!atRest) pagerState.animateScrollToPage(selectedTab)
    }

    // ② 拖拽起止 → 标记手势（甩动的落定要等物理动画跑完，故落定不在此刻回写）
    //    `dragging` 供 ⓪ 判「这一帧的偏移是不是手指造成的」——它比 dragEnds 更早置位，
    //    拖动一开始就能跟手，不必等抬手。
    LaunchedEffect(pagerState, sync) {
        pagerState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> sync.dragging = true
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    sync.dragging = false
                    sync.onDragEnd()
                }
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
