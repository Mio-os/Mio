package com.mine.minechat.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.minechat.core.designsystem.theme.color.blend.Blend
import com.mine.minechat.core.designsystem.theme.color.dynamiccolor.ColorSpec.SpecVersion
import com.mine.minechat.core.designsystem.theme.color.dynamiccolor.ColorSpecs
import com.mine.minechat.core.designsystem.theme.color.dynamiccolor.DynamicScheme
import com.mine.minechat.core.designsystem.theme.color.dynamiccolor.Variant
import com.mine.minechat.core.designsystem.theme.color.hct.Hct
import com.mine.minechat.core.designsystem.theme.color.palettes.TonalPalette
import com.mine.minechat.core.designsystem.theme.color.scheme.SchemeCmf
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.ThemeSpec
import com.mine.minechat.core.model.ThemeVariant

/**
 * 把 HCT 色系的 [DynamicScheme]（ui.theme.color 纯计算产物）映射成 Compose 的 [ColorScheme]。
 * 覆盖 Material3 全部色槽，与主题预设（PresetTheme）的 ColorScheme 同构，便于共用 MineChatTheme。
 */
fun DynamicScheme.toColorScheme(): ColorScheme {
    val s = this
    return if (isDark) {
        darkColorScheme(
            primary = Color(s.primary),
            onPrimary = Color(s.onPrimary),
            primaryContainer = Color(s.primaryContainer),
            onPrimaryContainer = Color(s.onPrimaryContainer),
            inversePrimary = Color(s.inversePrimary),
            secondary = Color(s.secondary),
            onSecondary = Color(s.onSecondary),
            secondaryContainer = Color(s.secondaryContainer),
            onSecondaryContainer = Color(s.onSecondaryContainer),
            tertiary = Color(s.tertiary),
            onTertiary = Color(s.onTertiary),
            tertiaryContainer = Color(s.tertiaryContainer),
            onTertiaryContainer = Color(s.onTertiaryContainer),
            background = Color(s.background),
            onBackground = Color(s.onBackground),
            surface = Color(s.surface),
            onSurface = Color(s.onSurface),
            surfaceVariant = Color(s.surfaceVariant),
            onSurfaceVariant = Color(s.onSurfaceVariant),
            surfaceTint = Color(s.surfaceTint),
            inverseSurface = Color(s.inverseSurface),
            inverseOnSurface = Color(s.inverseOnSurface),
            error = Color(s.error),
            onError = Color(s.onError),
            errorContainer = Color(s.errorContainer),
            onErrorContainer = Color(s.onErrorContainer),
            outline = Color(s.outline),
            outlineVariant = Color(s.outlineVariant),
            scrim = Color(s.scrim),
            surfaceBright = Color(s.surfaceBright),
            surfaceDim = Color(s.surfaceDim),
            surfaceContainer = Color(s.surfaceContainer),
            surfaceContainerHigh = Color(s.surfaceContainerHigh),
            surfaceContainerHighest = Color(s.surfaceContainerHighest),
            surfaceContainerLow = Color(s.surfaceContainerLow),
            surfaceContainerLowest = Color(s.surfaceContainerLowest),
            primaryFixed = Color(s.primaryFixed),
            primaryFixedDim = Color(s.primaryFixedDim),
            onPrimaryFixed = Color(s.onPrimaryFixed),
            onPrimaryFixedVariant = Color(s.onPrimaryFixedVariant),
            secondaryFixed = Color(s.secondaryFixed),
            secondaryFixedDim = Color(s.secondaryFixedDim),
            onSecondaryFixed = Color(s.onSecondaryFixed),
            onSecondaryFixedVariant = Color(s.onSecondaryFixedVariant),
            tertiaryFixed = Color(s.tertiaryFixed),
            tertiaryFixedDim = Color(s.tertiaryFixedDim),
            onTertiaryFixed = Color(s.onTertiaryFixed),
            onTertiaryFixedVariant = Color(s.onTertiaryFixedVariant),
        )
    } else {
        lightColorScheme(
            primary = Color(s.primary),
            onPrimary = Color(s.onPrimary),
            primaryContainer = Color(s.primaryContainer),
            onPrimaryContainer = Color(s.onPrimaryContainer),
            inversePrimary = Color(s.inversePrimary),
            secondary = Color(s.secondary),
            onSecondary = Color(s.onSecondary),
            secondaryContainer = Color(s.secondaryContainer),
            onSecondaryContainer = Color(s.onSecondaryContainer),
            tertiary = Color(s.tertiary),
            onTertiary = Color(s.onTertiary),
            tertiaryContainer = Color(s.tertiaryContainer),
            onTertiaryContainer = Color(s.onTertiaryContainer),
            background = Color(s.background),
            onBackground = Color(s.onBackground),
            surface = Color(s.surface),
            onSurface = Color(s.onSurface),
            surfaceVariant = Color(s.surfaceVariant),
            onSurfaceVariant = Color(s.onSurfaceVariant),
            surfaceTint = Color(s.surfaceTint),
            inverseSurface = Color(s.inverseSurface),
            inverseOnSurface = Color(s.inverseOnSurface),
            error = Color(s.error),
            onError = Color(s.onError),
            errorContainer = Color(s.errorContainer),
            onErrorContainer = Color(s.onErrorContainer),
            outline = Color(s.outline),
            outlineVariant = Color(s.outlineVariant),
            scrim = Color(s.scrim),
            surfaceBright = Color(s.surfaceBright),
            surfaceDim = Color(s.surfaceDim),
            surfaceContainer = Color(s.surfaceContainer),
            surfaceContainerHigh = Color(s.surfaceContainerHigh),
            surfaceContainerHighest = Color(s.surfaceContainerHighest),
            surfaceContainerLow = Color(s.surfaceContainerLow),
            surfaceContainerLowest = Color(s.surfaceContainerLowest),
            primaryFixed = Color(s.primaryFixed),
            primaryFixedDim = Color(s.primaryFixedDim),
            onPrimaryFixed = Color(s.onPrimaryFixed),
            onPrimaryFixedVariant = Color(s.onPrimaryFixedVariant),
            secondaryFixed = Color(s.secondaryFixed),
            secondaryFixedDim = Color(s.secondaryFixedDim),
            onSecondaryFixed = Color(s.onSecondaryFixed),
            onSecondaryFixedVariant = Color(s.onSecondaryFixedVariant),
            tertiaryFixed = Color(s.tertiaryFixed),
            tertiaryFixedDim = Color(s.tertiaryFixedDim),
            onTertiaryFixed = Color(s.onTertiaryFixed),
            onTertiaryFixedVariant = Color(s.onTertiaryFixedVariant),
        )
    }
}

// 平台固定手机（WATCH 形态暂不适用）；对比度（contrastLevel）与风格（variant）已开放为用户参数

/** [ThemeVariant] → MCU [Variant] 映射（model 不反向依赖 designsystem，映射收在本文件）。 */
private fun ThemeVariant.toVariant(): Variant = when (this) {
    ThemeVariant.TonalSpot -> Variant.TONAL_SPOT
    ThemeVariant.Vibrant -> Variant.VIBRANT
    ThemeVariant.Expressive -> Variant.EXPRESSIVE
    ThemeVariant.FruitSalad -> Variant.FRUIT_SALAD
    ThemeVariant.Rainbow -> Variant.RAINBOW
    ThemeVariant.Monochrome -> Variant.MONOCHROME
    ThemeVariant.Neutral -> Variant.NEUTRAL
    ThemeVariant.Fidelity -> Variant.FIDELITY
    ThemeVariant.Content -> Variant.CONTENT
}

/**
 * 自定义主题一次性生成（草稿态）：色数模式 + 规范 + 风格 + 种子色 + 对比度 + 明暗 → 完整 ColorScheme。
 * 创建页预览实时调用；保存时对明暗各调一次并经 [withBakedSchemes] 冻结持久化。
 *
 * 五条路径：
 * - 一色@Spec2021 / 一色@Spec2025：官方单种子派生（[ColorSpecs] 2021/2025 规范），
 *   色板形态由 [variant] 决定（九种，TONAL_SPOT 为默认）。
 * - 两色@融合 / 三色@融合：种子①走官方 TONAL_SPOT@2021 派生（**忽略 [variant]**）；种子②③经
 *   [Blend.harmonize]（色相向主色旋转 ≤15°，保彩度/色调）手工板替换 secondary/tertiary 色板
 *   （官方无多种子形态）。
 * - 两色@spec2026：官方 [SchemeCmf] 双种子精准还原（硬要求 2026，variant 恒 CMF，第二色原样作 tertiary 色板）。
 *
 * [contrastLevel]（-1.0 ~ +1.0，0=标准）五条路径全生效，作用于全部色槽的 ContrastCurve 插值。
 */
fun generateCustomThemeScheme(
    colorMode: ThemeColorMode,
    spec: ThemeSpec,
    variant: ThemeVariant,
    seedColorsArgb: List<Long>,
    contrastLevel: Double,
    dark: Boolean,
): ColorScheme {
    val seedArgb = seedColorsArgb.first().toInt()
    val sourceHct = Hct.fromInt(seedArgb)
    val scheme = when {
        colorMode == ThemeColorMode.One -> officialTonalSpot(
            specVersion = if (spec == ThemeSpec.Spec2025) SpecVersion.SPEC_2025 else SpecVersion.SPEC_2021,
            sourceHct = sourceHct,
            dark = dark,
            variant = variant.toVariant(),
            contrastLevel = contrastLevel,
        )
        colorMode == ThemeColorMode.Two && spec == ThemeSpec.Spec2026 -> SchemeCmf(
            listOf(sourceHct, Hct.fromInt(seedColorsArgb.getOrElse(1) { seedColorsArgb.first() }.toInt())),
            dark,
            contrastLevel,
        )
        else -> fusionScheme(
            sourceArgb = seedArgb,
            secondarySeedArgb = seedColorsArgb.getOrNull(1)?.toInt(),
            tertiarySeedArgb = seedColorsArgb.getOrNull(2)?.toInt(),
            dark = dark,
            contrastLevel = contrastLevel,
        )
    }
    return scheme.toColorScheme()
}

/** 官方单种子派生：指定 variant + 规范版本（2021/2025），全部色板由 [ColorSpecs] 产出。 */
private fun officialTonalSpot(
    specVersion: SpecVersion,
    sourceHct: Hct,
    dark: Boolean,
    variant: Variant,
    contrastLevel: Double,
): DynamicScheme {
    val colorSpec = ColorSpecs.get(specVersion)
    val platform = DynamicScheme.DEFAULT_PLATFORM
    return DynamicScheme(
        sourceHct,
        variant,
        dark,
        contrastLevel,
        platform,
        specVersion,
        colorSpec.getPrimaryPalette(variant, sourceHct, dark, platform, contrastLevel),
        colorSpec.getSecondaryPalette(variant, sourceHct, dark, platform, contrastLevel),
        colorSpec.getTertiaryPalette(variant, sourceHct, dark, platform, contrastLevel),
        colorSpec.getNeutralPalette(variant, sourceHct, dark, platform, contrastLevel),
        colorSpec.getNeutralVariantPalette(variant, sourceHct, dark, platform, contrastLevel),
        colorSpec.getErrorPalette(variant, sourceHct, dark, platform, contrastLevel),
    )
}

/**
 * 柔和协调（手工板）：主色/中性/错误色板沿用官方 TONAL_SPOT@2021 派生，
 * 种子②③经 [Blend.harmonize] 后手工建 [TonalPalette] 替换 secondary/tertiary。
 */
private fun fusionScheme(
    sourceArgb: Int,
    secondarySeedArgb: Int?,
    tertiarySeedArgb: Int?,
    dark: Boolean,
    contrastLevel: Double,
): DynamicScheme {
    val base = officialTonalSpot(
        SpecVersion.SPEC_2021,
        Hct.fromInt(sourceArgb),
        dark,
        Variant.TONAL_SPOT,
        contrastLevel,
    )
    return DynamicScheme(
        sourceColorHctList = base.sourceColorHctList,
        variant = base.variant,
        isDark = dark,
        contrastLevel = base.contrastLevel,
        platform = base.platform,
        specVersion = base.specVersion,
        primaryPalette = base.primaryPalette,
        secondaryPalette = secondarySeedArgb
            ?.let { TonalPalette.fromInt(Blend.harmonize(it, sourceArgb)) }
            ?: base.secondaryPalette,
        tertiaryPalette = tertiarySeedArgb
            ?.let { TonalPalette.fromInt(Blend.harmonize(it, sourceArgb)) }
            ?: base.tertiaryPalette,
        neutralPalette = base.neutralPalette,
        neutralVariantPalette = base.neutralVariantPalette,
        errorPalette = base.errorPalette,
    )
}

/** 一次性烘焙：按当前模式/规范/风格/种子/对比度生成明暗两套色板，扁平化冻结进持久化字段（保存时调用）。 */
fun CustomTheme.withBakedSchemes(): CustomTheme = copy(
    lightSchemeArgb = generateCustomThemeScheme(colorMode, spec, variant, seedColorsArgb, contrastLevel, dark = false).toArgbList(),
    darkSchemeArgb = generateCustomThemeScheme(colorMode, spec, variant, seedColorsArgb, contrastLevel, dark = true).toArgbList(),
)

/** 渲染期色板：只读冻结产物；产物缺失/损坏（槽数不符）返回 null，由调用方回退默认预设。 */
fun CustomTheme.frozenColorScheme(dark: Boolean): ColorScheme? {
    val frozen = if (dark) darkSchemeArgb else lightSchemeArgb
    return if (frozen.size == ColorSchemeArgbSize) colorSchemeFromArgbList(frozen) else null
}
