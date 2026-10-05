package com.mine.minechat.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

/** 自定义主题种子色数量：决定生成路径与创建页取色圈个数（创建时选定，编辑时回显，不再更改）。 */
enum class ThemeColorMode { One, Two, Three }

/**
 * 自定义主题生成规范（创建时选定并随主题冻结）：
 * 一色 → [Spec2021]/[Spec2025]（官方单种子派生）；两色 → [Fusion]/[Spec2026]；三色 → [Fusion]。
 * Fusion = 柔和协调（种子②③经 harmonize 手工板）；Spec2026 = 官方 SchemeCmf 双种子精准还原。
 */
enum class ThemeSpec { Spec2021, Spec2025, Fusion, Spec2026 }

/** 该色数下可选的规范（创建页齿轮弹窗「规范」档位；三色无可选项 → 弹窗内不渲染规范段）。 */
val ThemeColorMode.availableSpecs: List<ThemeSpec>
    get() = when (this) {
        ThemeColorMode.One -> listOf(ThemeSpec.Spec2021, ThemeSpec.Spec2025)
        ThemeColorMode.Two -> listOf(ThemeSpec.Fusion, ThemeSpec.Spec2026)
        ThemeColorMode.Three -> emptyList()
    }

/**
 * 生成风格（对应 MCU 的 Variant，创建页调色板按钮弹出，**仅一色可选**）：
 * 不含 CMF——CMF 绑定双色 SchemeCmf 双种子路径，单种子派生无此形态。
 * 两色/三色路径忽略本字段（融合基座恒 TonalSpot、2026 恒 CMF）。
 */
enum class ThemeVariant { TonalSpot, Vibrant, Expressive, FruitSalad, Rainbow, Monochrome, Neutral, Fidelity, Content }

/**
 * 自定义主题：创建/编辑保存时**一次性生成**——明暗两套完整色板当场冻结为 ARGB Long 列表
 * （槽位顺序与数量见 core:designsystem 的 ColorSchemeArgb，各 48 槽）；渲染端只读冻结产物，
 * 不再按种子实时重算。种子色与 [colorMode]/[spec]/[variant]/[contrastLevel] 仅用于编辑页回显与重新烘焙。
 *
 * @property id 唯一标识，同时可作为 [ThemeSettings.themeId] 被选中。
 * @property colorMode 种子色数量（一/两/三色），与 [seedColorsArgb] 大小对应。
 * @property spec 生成规范，与色数对应（见 [ThemeSpec] / [availableSpecs]）。
 * @property variant 生成风格（仅一色生效，见 [ThemeVariant]；两色/三色路径忽略）。
 * @property seedColorsArgb 种子色（ARGB，用 Long 存储避免 Int 符号位/溢出），大小由 [colorMode] 决定。
 * @property contrastLevel 对比度档位（-1.0 ~ +1.0，0.0=标准；作用于全部 ContrastCurve 插值）。
 * @property lightSchemeArgb 冻结产物：浅色 48 槽色板。
 * @property darkSchemeArgb 冻结产物：深色 48 槽色板。
 */
@Serializable
data class CustomTheme(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val colorMode: ThemeColorMode = ThemeColorMode.One,
    val spec: ThemeSpec = ThemeSpec.Spec2021,
    val variant: ThemeVariant = ThemeVariant.TonalSpot,
    val seedColorsArgb: List<Long> = listOf(DefaultSeedPrimary),
    val contrastLevel: Double = 0.0,
    val lightSchemeArgb: List<Long> = emptyList(),
    val darkSchemeArgb: List<Long> = emptyList(),
) {
    companion object {
        /** 默认种子色（创建页取色起点）：M3 基线的 primary / secondary / tertiary */
        const val DefaultSeedPrimary = 0xFF6750A4L
        const val DefaultSeedSecondary = 0xFF625B71L
        const val DefaultSeedTertiary = 0xFF7D5260L
    }
}

/** 创建页起点模板：按色数取默认规范与默认种子（一色=主色，两色=主+次，三色=主+次+第三）。 */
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
