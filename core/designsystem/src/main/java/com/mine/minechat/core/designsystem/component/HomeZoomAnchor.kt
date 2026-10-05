package com.mine.minechat.core.designsystem.component

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset

/**
 * 主页缩放转场锚点（2026-09-21 用户拍板：home 拆共享元素飞行，改整页缩放——
 * 聊天页朝胶囊收拢缩小、主页自同一锚点放大长出；用户资料页的头像/名称飞行保留——
 * 源端现为 home 设置页签顶部用户头，见 [UserProfileSharedKeys]）。
 *
 * 跨 feature 协作（报告方 = chat 输入栏胶囊节点，消费方 = app 壳缩放编排两层），两 feature
 * 互禁依赖 → 锚点上提公共层（约定同 [LocalSharedTransitionScope]）。未 provide 时为 null
 * （@Preview 等场景），消费方自动回退默认锚点（横向居中、纵向约 0.9 处——胶囊大致位置）。
 */
class HomeZoomAnchor {

    /**
     * 胶囊中心（根坐标系，px）：胶囊节点 onGloballyPositioned 报告。
     * 缩放动画本身是 graphicsLayer 纯变换、不触发重新布局 → 锚点天然冻结在手势必现时刻；
     * 键盘收展等真实布局变化才会重报（自愈更新）。
     */
    var pillCenter: Offset by mutableStateOf(Offset.Unspecified)
}

/** app 壳提供（AppNavHost 一份）；未包裹时为 null（消费方回退默认锚点） */
val LocalHomeZoomAnchor: ProvidableCompositionLocal<HomeZoomAnchor?> = compositionLocalOf { null }
