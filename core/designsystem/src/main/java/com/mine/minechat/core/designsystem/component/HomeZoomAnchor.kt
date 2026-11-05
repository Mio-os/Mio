package com.mine.minechat.core.designsystem.component

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

// 主页转场锚点（Container Transform 同款）：跨 feature 协作的公共层锚点，
// 未 provide 时为 null，消费方回退默认锚点
class HomeZoomAnchor {

    // 胶囊矩形（根坐标系，px）：胶囊节点 onGloballyPositioned 报告；
    // 转场动画纯变换不触发重布局，锚点天然冻结在转场起势时刻
    var pillRect: Rect by mutableStateOf(Rect(Offset.Zero, Offset.Zero))
}

// app 壳提供（AppNavHost 一份）；未包裹时为 null（消费方回退默认锚点）
val LocalHomeZoomAnchor: ProvidableCompositionLocal<HomeZoomAnchor?> = compositionLocalOf { null }
