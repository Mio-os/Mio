package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp

// 置顶时用户消息最多露出的高度（从消息底部往上算）；超长消息把开头滚到顶栏上方，把主屏留给回复。
internal val TopStageMaxPeekDp = 120.dp

// 发送后「用户消息置顶 → 回复在下方展开 → 触底无缝交棒给 FollowState」的舞台余量状态机。
// 留白走 LazyColumn 动态 contentPadding.bottom（零污染消息本体、零假 item）：
// - 首轮 / 历史不足一屏 / 历史多屏统一由单条不变量 slack = max(0, V - H_stage) 驱动；
// - 回复长破 V 的瞬间 slack 归零，交棒给 FollowState（autoScroll=true 续跟，autoScroll=false 止步）；
// - 短回复结束后静默维持舞台不瞬掉；用户滑离且末项已离屏时无感归零。
@Stable
internal class TopStageAnchor {
    var messageId: String? by mutableStateOf(null)
        private set

    var slackPx: Float by mutableFloatStateOf(0f)
        private set

    // 置顶动画或首屏展开期持有舞台：阻塞 FollowState 提前追底，交棒后立刻放行。
    var holdingAnchor: Boolean by mutableStateOf(false)
        private set

    // 本轮置顶动画执行中（防动画过程中被布局回写提前清场；mutableState 保证结束瞬间唤醒 FollowEffect 校准余量）。
    var programmaticScrolling: Boolean by mutableStateOf(false)
        internal set

    // 用户消息超长时的顶出偏移（px）；未超长 = 0。
    var anchorOffsetPx: Int by mutableIntStateOf(0)
        private set

    // 用户是否已手动滑离（滑离后本轮不再重吸，等末项离屏时无感清零余量）。
    private var releasedByUser: Boolean = false

    val isActive: Boolean get() = messageId != null || slackPx > 0.5f

    // 开启新一轮置顶：先给足一屏余量（V），确保 LazyColumn 有足够滚动行程把目标消息顶到视口上方。
    fun beginPin(targetMessageId: String, initialViewportNetPx: Float) {
        messageId = targetMessageId
        anchorOffsetPx = 0
        releasedByUser = false
        holdingAnchor = true
        slackPx = initialViewportNetPx.coerceAtLeast(0f)
    }

    fun updateAnchorOffset(offsetPx: Int) {
        anchorOffsetPx = offsetPx.coerceAtLeast(0)
    }

    // 用户手指主动滑动：立即放弃舞台占用（不抢读位）；余量在无可见位移时再清零。
    fun onUserScroll(layout: LazyListLayoutInfo, baseBottomPaddingPx: Float) {
        if (programmaticScrolling) return
        holdingAnchor = false
        releasedByUser = true
        tryDropSlackSilently(layout, baseBottomPaddingPx)
    }

    // 显式回底 / 恢复离场 / 切会话：立即清场。
    fun clear() {
        messageId = null
        anchorOffsetPx = 0
        releasedByUser = false
        holdingAnchor = false
        programmaticScrolling = false
        slackPx = 0f
    }

    // 布局驱动更新余量与交棒裁决：返回 true 表示本帧刚好满屏完成向 FollowState 交棒。
    fun onLayout(
        layout: LazyListLayoutInfo,
        baseBottomPaddingPx: Float,
        anchorRowIndex: Int,
        peekMaxPx: Int,
    ): Boolean {
        if (!isActive || programmaticScrolling) return false

        if (releasedByUser) {
            tryDropSlackSilently(layout, baseBottomPaddingPx)
            return false
        }

        val items = layout.visibleItemsInfo
        if (items.isEmpty()) return false
        val stageHeight = (layout.viewportEndOffset - baseBottomPaddingPx).coerceAtLeast(0f)
        if (anchorRowIndex < 0) {
            clear()
            return false
        }

        // 锚点还在视口下方（尚未滚到位）：保持一屏余量
        if (anchorRowIndex > items.last().index) {
            slackPx = stageHeight
            return false
        }

        val anchorItem = items.firstOrNull { it.index == anchorRowIndex }
        if (anchorItem == null) {
            // 锚点已滚出视口上方：余量归零并交棒
            val wasHolding = holdingAnchor
            clear()
            return wasHolding
        }

        val desiredOffset = (anchorItem.size - peekMaxPx).coerceAtLeast(0)
        if (desiredOffset != anchorOffsetPx) anchorOffsetPx = desiredOffset

        val lastItem = items.lastOrNull()
        val hasRealLastVisible = lastItem != null && lastItem.index == layout.totalItemsCount - 1
        if (!hasRealLastVisible) {
            // 真实末项已在视口底部之外 ⇒ 当前轮高度已超过一整屏，立即归零并无缝交棒
            val wasHolding = holdingAnchor
            clear()
            return wasHolding
        }

        // 当前轮可见舞台高度 = 真实末项底边 − 锚点可见顶边
        val stageTop = anchorItem.offset + anchorOffsetPx
        val turnVisibleHeight = ((lastItem.offset + lastItem.size) - stageTop).toFloat().coerceAtLeast(0f)
        val neededSlack = (stageHeight - turnVisibleHeight).coerceAtLeast(0f)

        if (neededSlack <= 0.5f) {
            val wasHolding = holdingAnchor
            clear()
            return wasHolding
        }

        slackPx = neededSlack
        return false
    }

    // 仅当真实末项已落到基础底锚线或下方（砍掉余量不会造成任何可见跳动）时才清零 slackPx。
    internal fun tryDropSlackSilently(layout: LazyListLayoutInfo, baseBottomPaddingPx: Float) {
        if (slackPx <= 0.5f) {
            clear()
            return
        }
        val items = layout.visibleItemsInfo
        if (items.isEmpty()) return
        val lastItem = items.last()
        val realLastOffBottom = lastItem.index < layout.totalItemsCount - 1
        val anchorLine = layout.viewportEndOffset - baseBottomPaddingPx
        val realLastPastAnchor = lastItem.index == layout.totalItemsCount - 1 &&
            (lastItem.offset + lastItem.size) >= anchorLine - 0.5f
        if (realLastOffBottom || realLastPastAnchor) {
            clear()
        }
    }
}
