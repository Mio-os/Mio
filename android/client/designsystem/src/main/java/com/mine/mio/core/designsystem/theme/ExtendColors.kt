package com.mine.mio.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// 扩展色板契约（68 槽）：M3 色槽之外的语义色（红/橙/绿/蓝/灰 × 10 档 + 领域专槽），
// 基线色表归属 L1 `:client:color`，经 `StylePack.resolveColors` 统一产出并通过 `MaterialTheme.extendColors` 消费。
@Immutable
data class ExtendColors(
    val red1: Color, val red2: Color, val red3: Color, val red4: Color, val red5: Color,
    val red6: Color, val red7: Color, val red8: Color, val red9: Color, val red10: Color,
    val orange1: Color, val orange2: Color, val orange3: Color, val orange4: Color, val orange5: Color,
    val orange6: Color, val orange7: Color, val orange8: Color, val orange9: Color, val orange10: Color,
    val green1: Color, val green2: Color, val green3: Color, val green4: Color, val green5: Color,
    val green6: Color, val green7: Color, val green8: Color, val green9: Color, val green10: Color,
    val blue1: Color, val blue2: Color, val blue3: Color, val blue4: Color, val blue5: Color,
    val blue6: Color, val blue7: Color, val blue8: Color, val blue9: Color, val blue10: Color,
    val gray1: Color, val gray2: Color, val gray3: Color, val gray4: Color, val gray5: Color,
    val gray6: Color, val gray7: Color, val gray8: Color, val gray9: Color, val gray10: Color,
    // 暗房/遮罩暗底（colorScheme.scrim）上的高对比前景亮色（看图器/图片角标/胶囊把手波形）
    val onScrim: Color,
    // 动态网格流体背景（基础色 + 三光斑）
    val meshBase: Color, val meshBlob1: Color, val meshBlob2: Color, val meshBlob3: Color,
    // 输入框装饰胶囊四色流光（蓝/红/黄/绿）
    val pillGlowBlue: Color, val pillGlowRed: Color, val pillGlowYellow: Color, val pillGlowGreen: Color,
    // ComfyUI 节点数据类型端口色
    val comfyModel: Color, val comfyClip: Color, val comfyVae: Color, val comfyConditioning: Color,
    val comfyLatent: Color, val comfyImage: Color, val comfyMask: Color, val comfyVideo: Color,
    val comfyFallback: Color,
)
