package com.mine.minechat.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

// 自定义主题种子色数量：决定生成路径与创建页取色圈个数（创建时选定，不再更改）
enum class ThemeColorMode { One, Two, Three }

// 自定义主题生成规范（创建时选定并随主题冻结）：一色→Spec2021/2025，两色→Fusion/Spec2026，三色→Fusion
enum class ThemeSpec { Spec2021, Spec2025, Fusion, Spec2026 }

// 该色数下可选的规范（三色无可选项 → 弹窗内不渲染规范段）
val ThemeColorMode.availableSpecs: List<ThemeSpec>
    get() = when (this) {
        ThemeColorMode.One -> listOf(ThemeSpec.Spec2021, ThemeSpec.Spec2025)
        ThemeColorMode.Two -> listOf(ThemeSpec.Fusion, ThemeSpec.Spec2026)
        ThemeColorMode.Three -> emptyList()
    }

// 生成风格（对应 MCU 的 Variant，仅一色可选；两色/三色路径忽略本字段）
enum class ThemeVariant { TonalSpot, Vibrant, Expressive, FruitSalad, Rainbow, Monochrome, Neutral, Fidelity, Content }

// 自定义主题：创建/编辑保存时一次性烘焙明暗两套 48 槽色板冻结；渲染端只读冻结产物
// 种子色与 colorMode/spec/variant/contrastLevel 仅用于编辑页回显与重新烘焙
@Serializable
data class CustomTheme(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val colorMode: ThemeColorMode = ThemeColorMode.One,
    val spec: ThemeSpec = ThemeSpec.Spec2021,
    val variant: ThemeVariant = ThemeVariant.TonalSpot,
    // 种子色（ARGB，Long 存储），大小由 colorMode 决定
    val seedColorsArgb: List<Long> = listOf(DefaultSeedPrimary),
    // 对比度档位（-1.0 ~ +1.0，0.0=标准）
    val contrastLevel: Double = 0.0,
    // 冻结产物：浅色 48 槽色板
    val lightSchemeArgb: List<Long> = emptyList(),
    // 冻结产物：深色 48 槽色板
    val darkSchemeArgb: List<Long> = emptyList(),
) {
    companion object {
        // 默认种子色（创建页取色起点）：M3 基线的 primary / secondary / tertiary
        const val DefaultSeedPrimary = 0xFF6750A4L
        const val DefaultSeedSecondary = 0xFF625B71L
        const val DefaultSeedTertiary = 0xFF7D5260L
    }
}

// 创建页起点模板：按色数取默认规范与默认种子
fun newCustomThemeTemplate(colorMode: ThemeColorMode): CustomTheme = CustomTheme(
    colorMode = colorMode,
    spec = when (colorMode) {
        ThemeColorMode.One -> ThemeSpec.Spec2021
        ThemeColorMode.Two -> ThemeSpec.Fusion
        ThemeColorMode.Three -> ThemeSpec.Fusion
    },
    seedColorsArgb = when (colorMode) {
        ThemeColorMode.One -> listOf(CustomTheme.DefaultSeedPrimary)
        ThemeColorMode.Two -> listOf(CustomTheme.DefaultSeedPrimary, CustomTheme.DefaultSeedSecondary)
        ThemeColorMode.Three -> listOf(
            CustomTheme.DefaultSeedPrimary,
            CustomTheme.DefaultSeedSecondary,
            CustomTheme.DefaultSeedTertiary,
        )
    },
)
