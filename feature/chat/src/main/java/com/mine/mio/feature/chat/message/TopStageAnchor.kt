package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

// 置顶时用户消息最多露出的高度（从消息底部往上算）；超长消息把开头滚到顶栏上方，把主屏留给回复。
internal val TopStageMaxPeekDp = 120.dp

// 末行自然高度的「未测量」哨兵（与流式过程态实测 0px 明确区分，避免误判溢出释放置顶）。
internal const val UnmeasuredNaturalHeightPx = -1

internal val LocalTopStageAnchor = compositionLocalOf<TopStageAnchor?> { null }

// 发送后「用户消息置顶 → 回复在下方展开 → 超出一屏后按 autoScroll 决定是否续跟」的声明式最小高度舞台。
// 声明式最小高度舞台核心原理：
// - 固定 LazyColumn contentPadding.bottom（只含基础留白，永不动态篡改）；
// - 给最后一条消息挂 layout 级 minHeight = max(0, V + anchorOffset - otherHeight)，流式吐字与思考展开/收起
//   在布局期同帧通过 maxOf(真实高度, minHeight) 生效，零延迟、零重算、收起永不塌底；
// - 键盘收起或高度收缩把锚点挤偏时，只要用户未手动滑离且尚未溢出，自动把锚点按回精确顶线。
@Stable
internal class TopStageAnchor {
    var messageId: String? by mutableStateOf(null)
        private set

    // 最后一条消息的最小布局高度（px）；在 Modifier.topStageMinHeight 的 layout 阶段读取，不触发条目重组合。
    var lastRowMinHeightPx: Int by mutableIntStateOf(0)
        private set

    // 本轮置顶动画执行中（期间阻塞 FollowState 提前追底；结束瞬间通过状态变化唤醒 FollowEffect 校准）。
    var programmaticScrolling: Boolean by mutableStateOf(false)
        internal set

    // 锚点是否处于自动保顶态（键盘收起或高度收缩挤偏时按回顶线；用户手滑或回复溢出接棒后释放，但保留 minHeight 防收起塌底）。
    var pinned: Boolean by mutableStateOf(false)
        private set

    // 置顶用户消息本身未垫高时的自然高度（px），用于超长消息计算顶出偏移。
    var anchorNaturalHeightPx: Int by mutableIntStateOf(0)
        private set

    // 用户消息超长时的顶出偏移（px）；未超长 = 0。
    var anchorOffsetPx: Int by mutableIntStateOf(0)
        private set

    // 缓存「锚点顶边到末行顶边」的距离（不含末行自身高度）与容器视口尺寸，
    // 供键盘升降及重试切走/重建回复行的同一帧同步算出精确 minHeight，彻底消除 1 帧异步相位差引起的下掉/回推。
    private var cachedOtherHeightPx: Int? by mutableStateOf(null)
    private var cachedStageHeightPx: Int by mutableIntStateOf(0)
    private var cachedViewportEndOffsetPx: Int = 0
    private var lastRowIsAnchor: Boolean = true

    // 末行最近一次未垫高时的真实内容高度（px，普通字段零重组开销；-1 = 未测量，0 = 实测 0px 流式过程态）；
    // 用于区分「真实溢出」「未测量」与「键盘弹出缩 minHeight 的瞬态过冲」。
    internal var lastRowNaturalHeightPx: Int = UnmeasuredNaturalHeightPx

    val isActive: Boolean get() = messageId != null || lastRowMinHeightPx > 0

    // 开启新一轮置顶：先把末行最小高度给足一屏，确保 LazyColumn 有足够滚动行程把用户消息顶到视口顶线。
    fun beginPin(
        targetMessageId: String,
        initialStageHeightPx: Int,
        viewportEndOffsetPx: Int = 0,
    ) {
        if (targetMessageId != messageId) {
            anchorNaturalHeightPx = 0
        }
        val stage = initialStageHeightPx.coerceAtLeast(0)
        messageId = targetMessageId
        anchorOffsetPx = 0
        cachedOtherHeightPx = null
        cachedStageHeightPx = stage
        cachedViewportEndOffsetPx = viewportEndOffsetPx
        lastRowIsAnchor = true
        lastRowNaturalHeightPx = UnmeasuredNaturalHeightPx
        pinned = false
        lastRowMinHeightPx = stage
    }

    // 键盘升降导致 innerPadding.bottom 逐帧变化时，在当前帧 measure/layout 之前同步更新 lastRowMinHeightPx：
    // contentPadding.bottom 减 -Δ 与 lastRowMinHeightPx 加 +Δ 落在同一布局帧内完全抵消（-Δ + Δ = 0），零位移零回弹。
    fun syncBottomPadding(baseBottomPaddingPx: Float) {
        if (!isActive || cachedViewportEndOffsetPx <= 0) return
        val stageHeight = (cachedViewportEndOffsetPx - baseBottomPaddingPx.roundToInt()).coerceAtLeast(0)
        cachedStageHeightPx = stageHeight
        val neededHeight = stageHeight + anchorOffsetPx
        val other = if (lastRowIsAnchor) 0 else (cachedOtherHeightPx ?: 0)
        lastRowMinHeightPx = (neededHeight - other).coerceAtLeast(0)
    }

    // 布局期同帧按当前末行身份解析精确最小高：
    // - 末行是锚点本人（首发首帧 / 点击重试旧回复被切走的一瞬）：当帧直接给整屏 neededHeight，不沿用旧回复的矮高度 ⇒ 锚点一像素不下掉；
    // - 末行是锚点下方的新回复（重试首包到达入列的一瞬）：当帧直接扣除已缓存的 otherHeight，零过冲零回弹。
    internal fun minHeightForLastRow(
        lastRowMessageId: String?,
        isAnchorRow: Boolean = (lastRowMessageId != null && lastRowMessageId == messageId),
    ): Int {
        if (!isActive) return 0
        if (lastRowMessageId == null) return lastRowMinHeightPx
        val neededHeight = (cachedStageHeightPx + anchorOffsetPx).coerceAtLeast(0)
        if (isAnchorRow) {
            lastRowIsAnchor = true
            return if (neededHeight > 0) neededHeight else lastRowMinHeightPx
        }
        lastRowIsAnchor = false
        val other = cachedOtherHeightPx
        if (other != null && neededHeight > 0) {
            return (neededHeight - other).coerceAtLeast(0)
        }
        return lastRowMinHeightPx
    }

    fun updateAnchorNaturalHeight(heightPx: Int) {
        if (heightPx > 0) anchorNaturalHeightPx = heightPx
    }

    fun computeAnchorOffset(fallbackHeightPx: Int, peekMaxPx: Int): Int {
        if (peekMaxPx <= 0) return 0
        val measured = if (anchorNaturalHeightPx > 0) anchorNaturalHeightPx else fallbackHeightPx
        return (measured - peekMaxPx).coerceAtLeast(0).also { anchorOffsetPx = it }
    }

    fun finishProgrammaticScroll(targetMessageId: String, userReleased: Boolean) {
        programmaticScrolling = false
        if (!userReleased && messageId == targetMessageId) {
            pinned = true
        }
    }

    // 用户手指主动滑动 / 阅读打断：立即放弃自动保顶（绝不抢回读位），但保留末行 minHeight 防止折叠塌陷。
    fun unpin() {
        if (programmaticScrolling) return
        pinned = false
    }

    // 切会话 / 关闭置顶开关 / 恢复读位：彻底清场。
    fun clear() {
        messageId = null
        lastRowMinHeightPx = 0
        anchorNaturalHeightPx = 0
        anchorOffsetPx = 0
        cachedOtherHeightPx = null
        cachedStageHeightPx = 0
        cachedViewportEndOffsetPx = 0
        lastRowIsAnchor = true
        lastRowNaturalHeightPx = UnmeasuredNaturalHeightPx
        pinned = false
        programmaticScrolling = false
    }

    // 当前是否仍处于舞台未满屏保护期（用于阻止流式首块 placeAtTail 或键盘瞬态过冲提前抢跳）。
    // 注意：当 lastRowMinHeightPx == 0 时，前置积木行已自行撑满甚至超出整屏舞台，此时任何正向 overhang 均为真实溢出。
    fun holdsTailInStage(layout: LazyListLayoutInfo, baseBottomPaddingPx: Float): Boolean {
        if (programmaticScrolling) return true
        if (!pinned) return false
        val overhang = layout.lastItemOverhangPx(baseBottomPaddingPx) ?: return true
        if (!overhang.isFinite()) return false
        if (lastRowMinHeightPx > 0 && lastRowNaturalHeightPx >= 0 && lastRowNaturalHeightPx <= lastRowMinHeightPx) return true
        return overhang <= 0.5f
    }

    // 根据最新布局几何刷新末行 minHeight；返回需要校正回顶的精确目标 offset（null 表示无需校正）。
    fun onLayout(
        layout: LazyListLayoutInfo,
        baseBottomPaddingPx: Float,
        anchorRowIndex: Int,
        peekMaxPx: Int,
    ): Int? {
        if (!isActive || programmaticScrolling) return null
        val items = layout.visibleItemsInfo
        if (items.isEmpty()) return null
        if (anchorRowIndex < 0 || anchorRowIndex >= layout.totalItemsCount) {
            clear()
            return null
        }

        val lastRowIndex = layout.totalItemsCount - 1
        cachedViewportEndOffsetPx = layout.viewportEndOffset
        val stageHeight = (layout.viewportEndOffset - baseBottomPaddingPx.roundToInt()).coerceAtLeast(0)
        cachedStageHeightPx = stageHeight
        val anchorItem = items.firstOrNull { it.index == anchorRowIndex }
        val lastItem = items.firstOrNull { it.index == lastRowIndex }

        val fallbackHeight = if (anchorItem != null && anchorRowIndex != lastRowIndex) anchorItem.size else 0
        val desiredOffset = computeAnchorOffset(fallbackHeight, peekMaxPx)
        val neededHeight = stageHeight + desiredOffset

        // 锚点还在视口下方（尚未滚到位）：维持一整屏最小高度
        if (anchorRowIndex > items.last().index) {
            lastRowMinHeightPx = neededHeight
            return null
        }

        // 更新「锚点顶边 → 末行顶边」高度（与末行自身及补白无关）
        val prevMinHeight = lastRowMinHeightPx
        if (anchorRowIndex == lastRowIndex) {
            // 末行就是置顶消息本人（首发首帧或重试切走旧回复期间）：
            // 末行需撑满整屏 neededHeight，但保留既有 cachedOtherHeightPx，供重试新回复入列首帧零延迟扣除。
            lastRowIsAnchor = true
            lastRowMinHeightPx = neededHeight
        } else {
            lastRowIsAnchor = false
            val otherHeight: Int? = when {
                anchorItem != null && lastItem != null -> (lastItem.offset - anchorItem.offset).coerceAtLeast(0)
                anchorItem != null && lastRowIndex == anchorRowIndex + 1 -> anchorItem.size.coerceAtLeast(0)
                anchorItem != null && lastRowIndex > items.last().index ->
                    (layout.viewportEndOffset - anchorItem.offset).coerceAtLeast(neededHeight)
                else -> cachedOtherHeightPx
            }
            if (otherHeight != null) {
                cachedOtherHeightPx = otherHeight
                lastRowMinHeightPx = (neededHeight - otherHeight).coerceAtLeast(0)
            }
        }

        if (!pinned) return null

        // 键盘弹出导致 minHeight 本帧刚收缩，等末行用新 minHeight 重测一帧后再判溢出，避免把空白当成溢出。
        if (lastRowMinHeightPx < prevMinHeight &&
            lastRowMinHeightPx > 0 &&
            lastRowNaturalHeightPx >= 0 && lastRowNaturalHeightPx <= lastRowMinHeightPx
        ) {
            return null
        }

        val overhang = layout.lastItemOverhangPx(baseBottomPaddingPx)
        val genuinelyOverflowed = anchorItem == null ||
            (overhang != null && !overhang.isFinite()) || (
                overhang != null && overhang > 0.5f &&
                    (lastRowMinHeightPx <= 0 || lastRowNaturalHeightPx < 0 || lastRowNaturalHeightPx > lastRowMinHeightPx)
                )
        // 回复已撑破一屏（或锚点已滚出视口上方）：释放自动保顶交棒给 FollowState，但保留 lastRowMinHeightPx 防折回塌底。
        if (genuinelyOverflowed) {
            pinned = false
            return null
        }

        // 键盘收起 / 输入栏变矮 / 高度微调把锚点挤离精确顶线：返回目标 offset 按回原位（1px 舍入容差防无效重排）。
        if (abs(anchorItem.offset - (-desiredOffset)) > 1) {
            return desiredOffset
        }
        return null
    }
}

// 挂在最后一条消息外层：仅在置顶舞台激活时挂 layout 级最小高度约束，非置顶态零额外布局节点开销。
internal fun Modifier.topStageMinHeight(
    anchor: TopStageAnchor?,
    messageId: String? = null,
    isAnchorRow: Boolean? = null,
): Modifier {
    if (anchor == null || !anchor.isActive) return this
    return layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        anchor.lastRowNaturalHeightPx = placeable.height
        val resolvedAnchor = isAnchorRow ?: (messageId != null && messageId == anchor.messageId)
        val minHeight = anchor.minHeightForLastRow(messageId, resolvedAnchor)
        val height = maxOf(placeable.height, minHeight).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(placeable.width, height) { placeable.place(0, 0) }
    }
}

// 挂在置顶消息本体（未垫高内容）上：精准量取其自然高度，供超长消息顶出偏移使用。
internal fun Modifier.topStageAnchorMeasure(anchor: TopStageAnchor?, messageId: String): Modifier {
    if (anchor == null || anchor.messageId != messageId) return this
    return onSizeChanged { size ->
        anchor.updateAnchorNaturalHeight(size.height)
    }
}
