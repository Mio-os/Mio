package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt

/**
 * 揭示容器（2026-10-18 六~十拍 → design/功能/块装箱/方案.md §6）：替代
 * `AnimatedVisibility(enter = expandVertically(), exit = shrinkVertically())` 的同观感实现。
 *
 * **为何换**：AnimatedVisibility 的尺寸动画逐帧用新约束重测内容——重内容（思考链/正文）每帧
 * 10ms 级重测量（真机 gfxinfo：帧 14.8ms 中动画段 10.5ms）。本容器内容以**满尺寸测一次**
 * （约束恒定 ⇒ 测量缓存），动画 = 容器报告高度逐帧插值 + `clipToBounds` 裁剪揭示。
 *
 * **观感沿革（用户逐帧验收驱动）**：七拍 LinearEasing 匀速 + 底边钉死 → 九拍还原顶边钉死
 * （展开从首行起揭示，阅读序）；十拍按用户令还原**最初弹簧行感**——`spring(NoBouncy,
 * StiffnessMediumLow)` 即 AnimatedVisibility expand/shrink 的默认 spec（快出、顺滑收势；
 * 匀速被用户否决：「一帧帧的卡」）。「收起少一节」真凶在 ReasoningStep 预览钳制同帧翻闸
 * （八拍闩锁修复），与本容器无关。
 *
 * 语义对齐 AnimatedVisibility：首帧已可见 ⇒ 直接满高不播动画（无伪首现）；收起期内容在场，
 * progress 归零才离组合。
 */
@Composable
internal fun RevealBox(visible: Boolean, content: @Composable () -> Unit) {
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "revealBox",
    )
    // 十二拍·组合门（实证留档）：`if (progress > 0f)` 直读动画态 = 每帧失效本组合作用域。改
    // derivedStateOf 后真机复测**无效**（gfxinfo 遍历段不变）——正确列映射归因反转：卡顿真身在
    // 遍历段的**窗口级 relayout**（弹窗窗口逐帧 resize，十三拍窗口解耦根治）与点开帧懒组合
    // spike，不在 Recomposer 组合段（回调段 0.4ms）。本写法仍保留：读法隔离合理且行为中性。
    val contentInComposition by remember { derivedStateOf { progress > 0f } }
    if (contentInComposition) {
        Box(
            Modifier
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val h = (placeable.height * progress).roundToInt()
                    // 顶边钉死（九拍还原）：展开从首行起揭示（阅读序，最初的形态）
                    layout(placeable.width, h) { placeable.place(0, 0) }
                },
        ) { content() }
    }
}
