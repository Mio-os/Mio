package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.core.LinearEasing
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
 * 揭示容器（2026-10-18 六拍/七拍 → design/功能/块装箱/方案.md §6）：替代
 * `AnimatedVisibility(enter = expandVertically(), exit = shrinkVertically())` 的同观感实现。
 *
 * **为何换**：AnimatedVisibility 的尺寸动画逐帧用新约束重测内容——重内容（思考链/正文）每帧
 * 10ms 级重测量（真机 gfxinfo：帧 14.8ms 中动画段 10.5ms）。本容器内容以**满尺寸测一次**
 * （约束恒定 ⇒ 测量缓存），动画 = 容器报告高度逐帧插值 + `clipToBounds` 裁剪揭示。
 *
 * **七/九拍两修（用户一帧回放定位）**：
 * ①缓动改 **LinearEasing**（匀速揭示）：FastOutSlowIn 快出段首帧直接掉 ~30% 高度（一帧回放里的
 *   瞬间缺口）、慢入段尾巴逐帧爬行（「一点一点加」）；裁剪类动画匀速 = 观感最平滑；
 * ②钉边：七拍试底边（猜接缝连续）→ 八拍证明「收起少一节」真凶是 ReasoningStep 预览钳制同帧
 *   翻闸（已闩锁修复）与钉边无关 → 九拍按用户令还原**顶边钉死**（展开从首行起揭示，阅读序）。
 *
 * 语义对齐 AnimatedVisibility：首帧已可见 ⇒ 直接满高不播动画（无伪首现）；收起期内容在场，
 * progress 归零才离组合。
 */
@Composable
internal fun RevealBox(visible: Boolean, content: @Composable () -> Unit) {
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = RevealMillis, easing = LinearEasing),
        label = "revealBox",
    )
    if (progress > 0f) {
        Box(
            Modifier
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val h = (placeable.height * progress).roundToInt()
                    // 顶边钉死（2026-10-18 九拍还原）：展开从首行起揭示（阅读序，用户要回「之前那种」）。
                    // 七拍曾试底边钉死（猜接缝连续）——八拍已证「收起少一节」真凶是 ReasoningStep 的
                    // 预览钳制同帧翻闸（已闩锁修复），与钉边无关；方向还原回顶锚。
                    layout(placeable.width, h) { placeable.place(0, 0) }
                },
        ) { content() }
    }
}

/** 揭示时长：200ms 匀速——每帧 ≈8% 高度，无首帧大步、无尾巴爬行。 */
internal const val RevealMillis = 200
