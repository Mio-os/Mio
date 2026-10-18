package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned

// 落位容差：块顶与可见顶边差距不足 1px 视为已对齐（防亚像素反复下发，幂等的兜底）
private const val AnchorTolerancePx = 1f

/**
 * 单值持有器（**非**快照态）：坐标上报点每次布局都写、读点只在点击回调（事件读）⇒ 不进快照系统，
 * 零无效重组。区别于 [com.mine.minechat.core.designsystem.component.HomeZoomAnchor]（跨 feature，
 * 读点在布局/动画里，故用 mutableStateOf）。
 */
internal class WindowY { var value = 0f }

/**
 * 「翻面落位」原语（2026-10-09，台账 #31）：代码块双击翻面时，把被翻的块顶对齐列表可见顶边。
 *
 * 存在理由 = LazyList 的**锚点越界换位**：item 内高度收缩后，若锚点的项内像素偏移 > 收缩后项高，
 * 测量端会把锚点让给**后一项**（`LazyListMeasureKt.java:127` 的 else 分支），此后翻回来也回不到原位
 * （锚点**之前**的项怎么长都不移动视口）。修法不是改观感（「翻面缩成小块」是既定语义），
 * 而是补上列表层缺失的那一次落位。
 *
 * **块顶屏幕位置在翻面中守恒**：锚点保持 `(K, O)` ⇒ 该项顶不动；锚点让给 `K+1` ⇒
 * 该项顶 = 视口顶 − O − spacing，同样不动。⇒ 一次像素补偿**永久正确**：不必等动画落地
 * （气泡 `animateContentSize` 把高度变化摊成 ~300ms 也不影响）、不依赖测量时机、
 * 不需要 item 下标（分页会变）与项内偏移（LazyList 内部量）。
 *
 * 分层：住 chat feature 内（与 [ScrollDirector] / [FollowState] 同层），**不上提 designsystem**
 * （feature 内闭环，designsystem 不该知道 chat 的列表）；上游组件只「报坐标 + 请求落位」，
 * 滚动执行权仍独家归 [ScrollDirector]（单写者铁律）。
 */
internal class ListAnchor(
    private val onShiftContent: (Float) -> Unit,
    private val onUserReading: () -> Unit = {},
) {

    /** 列表可见顶边（根坐标系 px）：LazyColumn 经 [trackListTop] 上报，布局变化自愈更新。 */
    private var listTopY = 0f

    fun reportListTop(y: Float) {
        listTopY = y
    }

    /**
     * 请求落位：块顶在可见顶边**之上**（`dy > 0` = 内容需下移）才下发；块完整可见时零动作
     * ⇒ 短块 / 顶边在屏内的常规翻面**零跳动**，手感与现状一致。
     */
    fun alignTop(blockTopY: Float) {
        val dy = listTopY - blockTopY
        if (dy > AnchorTolerancePx) onShiftContent(dy)
    }

    /**
     * 用户读位意图（十七拍 2026-10-18）：思考卡展开/收起等**用户点开**的高度变化前上报——
     * 用户在读这里，增长不得点火钉底传送。执行权归 [ScrollDirector]（UserReading 指令）。
     * 未接线（弹窗/Preview）时空转零副作用。
     */
    fun userReadingIntent() {
        onUserReading()
    }
}

/** 列表层 provide 一份；未包裹时为 null（@Preview / 弹层内）⇒ 消费方自动空转、零副作用。 */
internal val LocalListAnchor: ProvidableCompositionLocal<ListAnchor?> = compositionLocalOf { null }

/**
 * 列表可见顶边上报：挂在 LazyColumn 的 `.padding(top = …)` **之后**，拿到的才是内容区顶边。
 * 用 [androidx.compose.ui.layout.LayoutCoordinates.localToRoot]（接口成员）而非 `boundsInRoot()`——
 * 后者按父级裁剪，块顶在被视口裁掉时会报成视口顶，恰好毁掉本原语要判的「块顶在可见顶边之上」。
 */
internal fun Modifier.trackListTop(anchor: ListAnchor): Modifier =
    onGloballyPositioned { anchor.reportListTop(it.localToRoot(Offset.Zero).y) }

/**
 * 被翻块自身的顶边上报（同一坐标系 = 根）：每帧布局写 [WindowY]，读点只在双击回调。
 * 同样走 `localToRoot` 而非 `boundsInRoot()`——块顶被视口裁掉时（正是本原语要判的场景）仍必须报真实布局顶。
 */
internal fun Modifier.reportBlockTop(holder: WindowY): Modifier =
    onGloballyPositioned { holder.value = it.localToRoot(Offset.Zero).y }