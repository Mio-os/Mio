package com.mine.minechat.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.material3.Material3

// 毛玻璃 tint 透明度：主题色叠在模糊层上的强度（0.6 = 有色且透出背景纹理；拉到 0.9+ 退回半透明纯色）。
// 同时是 MineSolid 风格的混色权重（tint 与背景 lerp —— 两种风格观感同档）。
internal const val GlassTintAlpha = 0.6f
// fallbackColorEffect 兜底不透明度：无背景可糊时保证容器仍有可读底色
private const val GlassFallbackTintAlpha = 0.85f

/**
 * 毛玻璃容器样式（多彩毛玻璃）：blurRadius + 主题色 tint + 兜底 tint。
 * tint 色传各自「关闭毛玻璃」时的底色槽（surfaceContainerLow/surfaceContainerHigh/primaryContainer/inverseSurface），
 * 随主题预设自动换色；描边另走 [glassBorderColor]，两条线正交。
 * 2026-10-02 自 feature:chat 上提 designsystem（两次法则：chat 玻璃面 7 处 + AppSnackbar 第二模块消费）。
 */
@Composable
fun glassHazeStyle(tint: Color, blurRadius: Dp): HazeBlurStyle =
    HazeBlurStyle.Material3 {
        blurRadius(blurRadius)
        colorEffects(listOf(HazeColorEffect.tint(tint.copy(alpha = GlassTintAlpha))))
        fallbackColorEffect(HazeColorEffect.tint(tint.copy(alpha = GlassFallbackTintAlpha)))
    }

/**
 * 玻璃描边色：深色=中性白高光（玻璃边缘反光，不染品牌色）；浅色=outlineVariant 深色发丝线——
 * 白高光叠近白玻璃零对比度、浅色下等于不可见（2026-09-17 修复），与各元素「关毛玻璃」fallback 同槽。
 * 用当前应用主题 background 的亮度判明暗 —— 跟随 MineChat 自身 ColorMode，而非系统 isSystemInDarkTheme。
 */
@Composable
fun glassBorderColor(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
        Color.White.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
