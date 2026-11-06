package com.mine.minechat.core.designsystem.theme

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// M3 标准禁用透明度（禁用态 WCAG 豁免，低于正文对比度线是有意为之）
const val TextDisabledAlpha = 0.38f

// 文字颜色语义层：8 角色闭集，由主题槽一次派生；业务 Text 只读本层或继承（方案 → design/功能/文字颜色语义层/方案.md）
@Immutable
data class AppTextColors(
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val disabled: Color,
    val link: Color,
    val danger: Color,
    val success: Color,
    val warning: Color,
)

// 唯一派生口：角色全由现有槽/扩展板取值，零新增存储；tertiary 对比度不足时钳制（见 tertiaryOf）
fun textColors(colorScheme: ColorScheme, extend: ExtendColors): AppTextColors = AppTextColors(
    primary = colorScheme.onSurface,
    secondary = colorScheme.onSurfaceVariant,
    tertiary = tertiaryOf(colorScheme),
    disabled = colorScheme.onSurface.copy(alpha = TextDisabledAlpha),
    link = colorScheme.primary,
    danger = colorScheme.error,
    success = extend.green9,
    warning = extend.orange9,
)

// tertiary：onSurfaceVariant 对 surface 不足 3:1 时向 onSurface 二分收敛到恰好达标（单调，保可读性优先）
private fun tertiaryOf(colorScheme: ColorScheme): Color {
    val variant = colorScheme.onSurfaceVariant
    if (wcagContrast(variant, colorScheme.surface) >= TertiaryMinContrast) return variant
    var lo = 0f
    var hi = 1f
    repeat(TertiarySearchIterations) {
        val mid = (lo + hi) / 2f
        if (wcagContrast(lerp(variant, colorScheme.onSurface, mid), colorScheme.surface) >= TertiaryMinContrast) {
            hi = mid
        } else {
            lo = mid
        }
    }
    return lerp(variant, colorScheme.onSurface, hi)
}

private const val TertiaryMinContrast = 3.0
private const val TertiarySearchIterations = 24

// WCAG 相对亮度对比度（与正文 4.5 / 大字 3.0 同一把尺）
private fun wcagContrast(a: Color, b: Color): Double {
    val la = wcagLuminance(a)
    val lb = wcagLuminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

private fun wcagLuminance(c: Color): Double {
    fun channel(v: Float): Double {
        val s = v.coerceIn(0f, 1f).toDouble()
        return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
}

// 组合兜底 = 浅色基线（同 extendColors 先例）；MineChatTheme 装配时按当前主题覆盖
val LocalTextColors = compositionLocalOf { textColors(lightColorScheme(), lightExtendColors()) }

// 读取文字角色，随主题/明暗自动跟随
val MaterialTheme.textColors: AppTextColors
    @Composable
    @ReadOnlyComposable
    get() = LocalTextColors.current

@Preview(showBackground = true)
@Composable
private fun AppTextColorsPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("正文 primary", color = MaterialTheme.textColors.primary)
            Text("次要 secondary", color = MaterialTheme.textColors.secondary)
            Text("元信息 tertiary", color = MaterialTheme.textColors.tertiary)
            Text("禁用 disabled", color = MaterialTheme.textColors.disabled)
            Text("链接 link", color = MaterialTheme.textColors.link)
            Text("错误 danger", color = MaterialTheme.textColors.danger)
            Text("成功 success", color = MaterialTheme.textColors.success)
            Text("警告 warning", color = MaterialTheme.textColors.warning)
        }
    }
}
