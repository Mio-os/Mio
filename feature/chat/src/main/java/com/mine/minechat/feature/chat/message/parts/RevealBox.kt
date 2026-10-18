package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
 * **展开过即保留组合（十四拍·A 路根治）**：StreamProbe 实测——收起卸载 ⇒ 再点开现场重组
 * 隐藏步骤全链 21~31ms（超一帧预算的整帧 spike = 「点开思考卡一下」的真身）。改为展开过的
 * 内容**不再卸载**（收起 = 裁剪到 0 高度，组合在场、约束恒定测量缓存不失效、0 高度零绘制），
 * 再点开零重建、动画直接跑。代价 = 展开过的卡常驻组合树；滚动离场由列表生命周期统一处置。
 * 首次展开仍付一次性组合成本（内容首次入组——与旧版首开同价）。语义保留：首帧已可见 ⇒
 * 直接满高不播动画（无伪首现）。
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
    // 十四拍·A 路：once-composed 门——展开过的内容保留组合（不随 progress 归零卸载）。
    // 旧 `derivedStateOf { progress > 0f }` 组合门（十二拍）随卸载逻辑一并退役：其理论（组合段
    // 成本）已被列映射修正证伪（真身在窗口 resize 十三拍 / 点开帧懒组合即本拍），且保留组合后
    // 无「归零卸载」语义可言。
    var everComposed by remember { mutableStateOf(false) }
    if (visible) everComposed = true
    if (everComposed) {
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
