package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt

/**
 * 揭示容器（2026-10-18 六拍，卡顿对症 → design/功能/块装箱/方案.md §6）：替代
 * `AnimatedVisibility(enter = expandVertically(), exit = shrinkVertically())` 的同观感实现。
 *
 * **为何换**：AnimatedVisibility 的尺寸动画逐帧用新约束重测内容——重内容（思考链/正文）每帧
 * 10ms 级重测量（真机 gfxinfo：帧 14.8ms 中动画段 10.5ms）。本容器内容以**满尺寸测一次**
 * （约束恒定 ⇒ 测量缓存），动画 = 容器报告高度逐帧插值 + `clipToBounds` 裁剪揭示——观感不变
 * （展开被容器一寸寸露出、收起被容器挡掉、关完才不渲染），每帧只剩廉价重摆位。
 *
 * 语义对齐 AnimatedVisibility：首帧已可见 ⇒ 直接满高不播动画（无伪首现）；收起期内容在场，
 * progress 归零才离组合。
 */
@Composable
internal fun RevealBox(visible: Boolean, content: @Composable () -> Unit) {
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = RevealMillis),
        label = "revealBox",
    )
    if (progress > 0f) {
        Box(
            Modifier
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val h = (placeable.height * progress).roundToInt()
                    layout(placeable.width, h) { placeable.place(0, 0) }
                },
        ) { content() }
    }
}

/** 揭示时长：160ms（每帧预算紧的机器上更少动画帧 = 更少跨 16.7ms 线的窗口，观感更跟手）。 */
internal const val RevealMillis = 160
