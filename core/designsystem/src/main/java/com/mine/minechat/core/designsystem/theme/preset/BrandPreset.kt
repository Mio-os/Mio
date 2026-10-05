package com.mine.minechat.core.designsystem.theme.preset

import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.PresetTheme

/**
 * 品牌蓝预设（默认主题）：沿用 MineChat 品牌主色，与 launcher 图标一致。
 * 覆盖 Material3 全部 48 个色槽（light + dark 各一套），不留默认基线兜底；
 * secondary/tertiary 取品牌蓝的邻近色阶，error 用 Material3 标准红，保证与主色一致。
 */
val BrandPreset by lazy {
    PresetTheme(
        id = "brand",
        name = { Text(stringResource(id = R.string.theme_name_brand)) },
        standardLight = lightScheme,
        standardDark = darkScheme,
    )
}

private val primaryLight = Color(0xFF1F6FEB)
private val onPrimaryLight = Color(0xFFFFFFFF)
private val primaryContainerLight = Color(0xFFD9E2FF)
private val onPrimaryContainerLight = Color(0xFF001A41)
private val secondaryLight = Color(0xFF565E71)
private val onSecondaryLight = Color(0xFFFFFFFF)
private val secondaryContainerLight = Color(0xFFDAE2F9)
private val onSecondaryContainerLight = Color(0xFF141C2B)
private val tertiaryLight = Color(0xFF6A5A7F)
private val onTertiaryLight = Color(0xFFFFFFFF)
private val tertiaryContainerLight = Color(0xFFF1DAFD)
private val onTertiaryContainerLight = Color(0xFF261334)
private val errorLight = Color(0xFFBA1A1A)
private val onErrorLight = Color(0xFFFFFFFF)
private val errorContainerLight = Color(0xFFFFDAD6)
private val onErrorContainerLight = Color(0xFF93000A)
private val backgroundLight = Color(0xFFF8F9FF)
private val onBackgroundLight = Color(0xFF191C20)
private val surfaceLight = Color(0xFFFFFFFF)
private val onSurfaceLight = Color(0xFF191C20)
private val surfaceVariantLight = Color(0xFFE0E2EC)
private val onSurfaceVariantLight = Color(0xFF44464F)
private val outlineLight = Color(0xFF757780)
private val outlineVariantLight = Color(0xFFC4C6D0)
private val scrimLight = Color(0xFF000000)
private val inverseSurfaceLight = Color(0xFF2E3138)
private val inverseOnSurfaceLight = Color(0xFFF1F2F8)
private val inversePrimaryLight = Color(0xFFADC6FF)
private val surfaceDimLight = Color(0xFFDADCE6)
private val surfaceBrightLight = Color(0xFFFFFFFF)
private val surfaceContainerLowestLight = Color(0xFFFFFFFF)
private val surfaceContainerLowLight = Color(0xFFF3F4F9)
private val surfaceContainerLight = Color(0xFFECEEF4)
private val surfaceContainerHighLight = Color(0xFFE6E8EF)
private val surfaceContainerHighestLight = Color(0xFFE0E2EC)
// surfaceTint = primary（M3/HCT 规范：surfaceColorAtElevation 的染色剂；
// 旧纯白占位致浅色模式抽屉选中气泡「白上白」与容器同色不可见，2026-09-17 修复）
private val surfaceTintLight = Color(0xFF1F6FEB)
// 补齐 12 个 Fixed 色槽：纯白占位，明暗同值
private val primaryFixedLight = Color(0xFFFFFFFF)
private val primaryFixedDimLight = Color(0xFFFFFFFF)
private val onPrimaryFixedLight = Color(0xFFFFFFFF)
private val onPrimaryFixedVariantLight = Color(0xFFFFFFFF)
private val secondaryFixedLight = Color(0xFFFFFFFF)
private val secondaryFixedDimLight = Color(0xFFFFFFFF)
private val onSecondaryFixedLight = Color(0xFFFFFFFF)
private val onSecondaryFixedVariantLight = Color(0xFFFFFFFF)
private val tertiaryFixedLight = Color(0xFFFFFFFF)
private val tertiaryFixedDimLight = Color(0xFFFFFFFF)
private val onTertiaryFixedLight = Color(0xFFFFFFFF)
private val onTertiaryFixedVariantLight = Color(0xFFFFFFFF)

private val primaryDark = Color(0xFFADC6FF)
private val onPrimaryDark = Color(0xFF002E69)
private val primaryContainerDark = Color(0xFF004494)
private val onPrimaryContainerDark = Color(0xFFD9E2FF)
private val secondaryDark = Color(0xFFBCC7DC)
private val onSecondaryDark = Color(0xFF273041)
private val secondaryContainerDark = Color(0xFF3E4858)
private val onSecondaryContainerDark = Color(0xFFDAE2F9)
private val tertiaryDark = Color(0xFFD9BDEC)
private val onTertiaryDark = Color(0xFF3A2749)
private val tertiaryContainerDark = Color(0xFF523D61)
private val onTertiaryContainerDark = Color(0xFFF1DAFD)
private val errorDark = Color(0xFFFFB4AB)
private val onErrorDark = Color(0xFF690005)
private val errorContainerDark = Color(0xFF93000A)
private val onErrorContainerDark = Color(0xFFFFDAD6)
private val backgroundDark = Color(0xFF111318)
private val onBackgroundDark = Color(0xFFE2E2E9)
private val surfaceDark = Color(0xFF111318)
private val onSurfaceDark = Color(0xFFE2E2E9)
private val surfaceVariantDark = Color(0xFF44464F)
private val onSurfaceVariantDark = Color(0xFFC4C6D0)
private val outlineDark = Color(0xFF8E9099)
private val outlineVariantDark = Color(0xFF44464F)
private val scrimDark = Color(0xFF000000)
private val inverseSurfaceDark = Color(0xFFF1F2F8)
private val inverseOnSurfaceDark = Color(0xFF2E3138)
private val inversePrimaryDark = Color(0xFF1F6FEB)
private val surfaceDimDark = Color(0xFF111318)
private val surfaceBrightDark = Color(0xFF2F323B)
private val surfaceContainerLowestDark = Color(0xFF0A0B0F)
private val surfaceContainerLowDark = Color(0xFF171A20)
private val surfaceContainerDark = Color(0xFF1D2026)
private val surfaceContainerHighDark = Color(0xFF262932)
private val surfaceContainerHighestDark = Color(0xFF2F323B)
private val surfaceTintDark = Color(0xFFADC6FF)   // = primaryDark（同规范，深色抬亮染色）
private val primaryFixedDark = Color(0xFFFFFFFF)
private val primaryFixedDimDark = Color(0xFFFFFFFF)
private val onPrimaryFixedDark = Color(0xFFFFFFFF)
private val onPrimaryFixedVariantDark = Color(0xFFFFFFFF)
private val secondaryFixedDark = Color(0xFFFFFFFF)
private val secondaryFixedDimDark = Color(0xFFFFFFFF)
private val onSecondaryFixedDark = Color(0xFFFFFFFF)
private val onSecondaryFixedVariantDark = Color(0xFFFFFFFF)
private val tertiaryFixedDark = Color(0xFFFFFFFF)
private val tertiaryFixedDimDark = Color(0xFFFFFFFF)
private val onTertiaryFixedDark = Color(0xFFFFFFFF)
private val onTertiaryFixedVariantDark = Color(0xFFFFFFFF)

private val lightScheme = lightColorScheme(
    primary = primaryLight,
    onPrimary = onPrimaryLight,
    primaryContainer = primaryContainerLight,
    onPrimaryContainer = onPrimaryContainerLight,
    secondary = secondaryLight,
    onSecondary = onSecondaryLight,
    secondaryContainer = secondaryContainerLight,
    onSecondaryContainer = onSecondaryContainerLight,
    tertiary = tertiaryLight,
    onTertiary = onTertiaryLight,
    tertiaryContainer = tertiaryContainerLight,
    onTertiaryContainer = onTertiaryContainerLight,
    error = errorLight,
    onError = onErrorLight,
    errorContainer = errorContainerLight,
    onErrorContainer = onErrorContainerLight,
    background = backgroundLight,
    onBackground = onBackgroundLight,
    surface = surfaceLight,
    onSurface = onSurfaceLight,
    surfaceVariant = surfaceVariantLight,
    onSurfaceVariant = onSurfaceVariantLight,
    outline = outlineLight,
    outlineVariant = outlineVariantLight,
    scrim = scrimLight,
    inverseSurface = inverseSurfaceLight,
    inverseOnSurface = inverseOnSurfaceLight,
    inversePrimary = inversePrimaryLight,
    surfaceDim = surfaceDimLight,
    surfaceBright = surfaceBrightLight,
    surfaceContainerLowest = surfaceContainerLowestLight,
    surfaceContainerLow = surfaceContainerLowLight,
    surfaceContainer = surfaceContainerLight,
    surfaceContainerHigh = surfaceContainerHighLight,
    surfaceContainerHighest = surfaceContainerHighestLight,
    surfaceTint = surfaceTintLight,
    primaryFixed = primaryFixedLight,
    primaryFixedDim = primaryFixedDimLight,
    onPrimaryFixed = onPrimaryFixedLight,
    onPrimaryFixedVariant = onPrimaryFixedVariantLight,
    secondaryFixed = secondaryFixedLight,
    secondaryFixedDim = secondaryFixedDimLight,
    onSecondaryFixed = onSecondaryFixedLight,
    onSecondaryFixedVariant = onSecondaryFixedVariantLight,
    tertiaryFixed = tertiaryFixedLight,
    tertiaryFixedDim = tertiaryFixedDimLight,
    onTertiaryFixed = onTertiaryFixedLight,
    onTertiaryFixedVariant = onTertiaryFixedVariantLight,
)

private val darkScheme = darkColorScheme(
    primary = primaryDark,
    onPrimary = onPrimaryDark,
    primaryContainer = primaryContainerDark,
    onPrimaryContainer = onPrimaryContainerDark,
    secondary = secondaryDark,
    onSecondary = onSecondaryDark,
    secondaryContainer = secondaryContainerDark,
    onSecondaryContainer = onSecondaryContainerDark,
    tertiary = tertiaryDark,
    onTertiary = onTertiaryDark,
    tertiaryContainer = tertiaryContainerDark,
    onTertiaryContainer = onTertiaryContainerDark,
    error = errorDark,
    onError = onErrorDark,
    errorContainer = errorContainerDark,
    onErrorContainer = onErrorContainerDark,
    background = backgroundDark,
    onBackground = onBackgroundDark,
    surface = surfaceDark,
    onSurface = onSurfaceDark,
    surfaceVariant = surfaceVariantDark,
    onSurfaceVariant = onSurfaceVariantDark,
    outline = outlineDark,
    outlineVariant = outlineVariantDark,
    scrim = scrimDark,
    inverseSurface = inverseSurfaceDark,
    inverseOnSurface = inverseOnSurfaceDark,
    inversePrimary = inversePrimaryDark,
    surfaceDim = surfaceDimDark,
    surfaceBright = surfaceBrightDark,
    surfaceContainerLowest = surfaceContainerLowestDark,
    surfaceContainerLow = surfaceContainerLowDark,
    surfaceContainer = surfaceContainerDark,
    surfaceContainerHigh = surfaceContainerHighDark,
    surfaceContainerHighest = surfaceContainerHighestDark,
    surfaceTint = surfaceTintDark,
    primaryFixed = primaryFixedDark,
    primaryFixedDim = primaryFixedDimDark,
    onPrimaryFixed = onPrimaryFixedDark,
    onPrimaryFixedVariant = onPrimaryFixedVariantDark,
    secondaryFixed = secondaryFixedDark,
    secondaryFixedDim = secondaryFixedDimDark,
    onSecondaryFixed = onSecondaryFixedDark,
    onSecondaryFixedVariant = onSecondaryFixedVariantDark,
    tertiaryFixed = tertiaryFixedDark,
    tertiaryFixedDim = tertiaryFixedDimDark,
    onTertiaryFixed = onTertiaryFixedDark,
    onTertiaryFixedVariant = onTertiaryFixedVariantDark,
)