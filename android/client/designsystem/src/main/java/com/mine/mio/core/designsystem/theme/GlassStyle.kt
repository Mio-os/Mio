package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.material3.Material3

// 毛玻璃 tint 透明度：主题色叠在模糊层上的强度（0.6 = 有色且透出背景纹理；拉到 0.9+ 退回半透明纯色）。
// 同时是 MineSolid 风格的混色权重（tint 与背景 lerp —— 两种风格观感同档）。
internal const val GlassTintAlpha = 0.6f
// fallbackColorEffect 兜底不透明度：无背景可糊时保证容器仍有可读底色
private const val GlassFallbackTintAlpha = 0.85f

// 毛玻璃容器样式（多彩毛玻璃）：blurRadius + 主题色 tint + 兜底 tint，随主题预设与材质配方自动换色
@Composable
fun glassHazeStyle(
    tint: Color,
    blurRadius: Dp,
    tintAlpha: Float = GlassTintAlpha,
): HazeBlurStyle =
    HazeBlurStyle.Material3 {
        blurRadius(blurRadius)
        colorEffects(listOf(HazeColorEffect.tint(tint.copy(alpha = tintAlpha.coerceIn(0.2f, 0.98f)))))
        fallbackColorEffect(HazeColorEffect.tint(tint.copy(alpha = GlassFallbackTintAlpha)))
    }

// 玻璃描边色：深色走 onSurface 柔和高光、浅色走 outlineVariant 发丝线，全走主题槽位零硬编码
@Composable
fun glassBorderColor(): Color =
    if (LocalDarkMode.current) {
        MaterialTheme.styleColors.colorScheme.onSurface.copy(alpha = 0.16f)
    } else {
        MaterialTheme.styleColors.colorScheme.outlineVariant
    }
