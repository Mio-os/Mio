package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt

// 揭示容器：满尺寸测一次 + 高度插值 + clipToBounds 裁剪，展开/收起共用；
// 展开过的内容保留组合（收起 = 裁到 0 高度），再点开零重建。
// 2026-11-08 用户拍板：spring(MediumLow ≈300ms) 改 tween(120ms)——快而有过渡，
// 消除旧观感的弹簧拖尾与外壳追尾空白（旧消费方已不被主路径渲染，无旧观感风险）。
private const val RevealMillis = 120

@Composable
internal fun RevealBox(visible: Boolean, content: @Composable () -> Unit) {
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(RevealMillis),
        label = "revealBox",
    )
    // once-composed 门：展开过的内容保留组合，不随 progress 归零卸载
    var everComposed by remember { mutableStateOf(false) }
    if (visible) everComposed = true
    if (everComposed) {
        Box(
            Modifier
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val h = (placeable.height * progress).roundToInt()
                    // 顶边钉死：展开从首行起揭示（阅读序）
                    layout(placeable.width, h) { placeable.place(0, 0) }
                },
        ) { content() }
    }
}
