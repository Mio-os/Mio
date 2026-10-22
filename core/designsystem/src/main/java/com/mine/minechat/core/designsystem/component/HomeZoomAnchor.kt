package com.mine.minechat.core.designsystem.component

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/**
 * 主页转场锚点（**Container Transform 同款**，2026-10-23 用户拍板：焦点缩放 → 容器变换——
 * 形状自胶囊矩形〔bounds+圆角〕逐帧 morph 至全屏，内容交叉淡化；参照 AOSP `TransitionAnimator`
 * 与 MDC `MaterialContainerTransform`，参照库拉于 D:\Mine）。
 *
 * 跨 feature 协作（报告方 = chat 输入栏胶囊节点，消费方 = app 壳转场编排层），两 feature
 * 互禁依赖 → 锚点上提公共层（约定同 [LocalSharedTransitionScope]）。未 provide 时为 null
 * （@Preview 等场景），消费方自动回退默认锚点（横向居中、纵向约 0.9 处的胶囊位形）。
 */
class HomeZoomAnchor {

    /**
     * 胶囊矩形（根坐标系，px）：胶囊节点 onGloballyPositioned 报告。
     * 转场动画本身是纯变换、不触发重新布局 ⇒ 锚点天然冻结在转场起势时刻；
     * 键盘收展等真实布局变化才会重报（自愈更新）。
     */
    var pillRect: Rect by mutableStateOf(Rect(Offset.Zero, Offset.Zero))
}

/** app 壳提供（AppNavHost 一份）；未包裹时为 null（消费方回退默认锚点） */
val LocalHomeZoomAnchor: ProvidableCompositionLocal<HomeZoomAnchor?> = compositionLocalOf { null }
