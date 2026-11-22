package com.mine.minechat.core.designsystem.theme.preset

import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.PresetTheme

// 马卡龙预设：取自马卡龙色系（樱花粉 #F8C8DC 主容器 + 海盐青 #B5EAD7 辅容器 + 薰衣草紫 #D8B4E2 点缀容器），
// 前景强调色同色相压深保文字对比度，底板走微粉奶白 / 丝绒莓炭，覆盖 M3 全部 48 色槽（明暗各一套）
val MacaronPreset by lazy {
    PresetTheme(
        id = "macaron",
        name = { Text(stringResource(id = R.string.theme_name_macaron)) },
        standardLight = lightScheme,
        standardDark = darkScheme,
    )
}

private val primaryLight = Color(0xFFBA4577)
private val onPrimaryLight = Color(0xFFFFFFFF)
private val primaryContainerLight = Color(0xFFF8C8DC)
private val onPrimaryContainerLight = Color(0xFF5B1937)
private val secondaryLight = Color(0xFF337864)
private val onSecondaryLight = Color(0xFFFFFFFF)
private val secondaryContainerLight = Color(0xFFB5EAD7)
private val onSecondaryContainerLight = Color(0xFF10382C)
private val tertiaryLight = Color(0xFF7B5096)
private val onTertiaryLight = Color(0xFFFFFFFF)
private val tertiaryContainerLight = Color(0xFFD8B4E2)
private val onTertiaryContainerLight = Color(0xFF361A47)
private val errorLight = Color(0xFFC23B55)
private val onErrorLight = Color(0xFFFFFFFF)
private val errorContainerLight = Color(0xFFFFD9DF)
private val onErrorContainerLight = Color(0xFF701126)
private val backgroundLight = Color(0xFFFFF9FB)
private val onBackgroundLight = Color(0xFF2B2126)
private val surfaceLight = Color(0xFFFFF9FB)
private val onSurfaceLight = Color(0xFF2B2126)
private val surfaceVariantLight = Color(0xFFF2E3EA)
private val onSurfaceVariantLight = Color(0xFF695860)
private val outlineLight = Color(0xFF9C8892)
private val outlineVariantLight = Color(0xFFE5D3DC)
private val scrimLight = Color(0xFF000000)
private val inverseSurfaceLight = Color(0xFF382C32)
private val inverseOnSurfaceLight = Color(0xFFFCEFF4)
private val inversePrimaryLight = Color(0xFFF8B8D3)
private val surfaceDimLight = Color(0xFFEBD9E2)
private val surfaceBrightLight = Color(0xFFFFFFFF)
private val surfaceContainerLowestLight = Color(0xFFFFFFFF)
private val surfaceContainerLowLight = Color(0xFFFCF2F6)
private val surfaceContainerLight = Color(0xFFF7EAF0)
private val surfaceContainerHighLight = Color(0xFFF2E2EA)
private val surfaceContainerHighestLight = Color(0xFFEBD8E2)
private val surfaceTintLight = Color(0xFFBA4577)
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

private val primaryDark = Color(0xFFF8B8D3)
private val onPrimaryDark = Color(0xFF4F142F)
private val primaryContainerDark = Color(0xFF6D2A49)
private val onPrimaryContainerDark = Color(0xFFFFD9E8)
private val secondaryDark = Color(0xFFA8E4CE)
private val onSecondaryDark = Color(0xFF0E372A)
private val secondaryContainerDark = Color(0xFF254D40)
private val onSecondaryContainerDark = Color(0xFFCEF5E7)
private val tertiaryDark = Color(0xFFDCBDF0)
private val onTertiaryDark = Color(0xFF361C47)
private val tertiaryContainerDark = Color(0xFF513564)
private val onTertiaryContainerDark = Color(0xFFF2DEFF)
private val errorDark = Color(0xFFFFB2BE)
private val onErrorDark = Color(0xFF660F24)
private val errorContainerDark = Color(0xFF8E223B)
private val onErrorContainerDark = Color(0xFFFFD9DF)
private val backgroundDark = Color(0xFF191518)
private val onBackgroundDark = Color(0xFFF2E9EE)
private val surfaceDark = Color(0xFF191518)
private val onSurfaceDark = Color(0xFFF2E9EE)
private val surfaceVariantDark = Color(0xFF44373F)
private val onSurfaceVariantDark = Color(0xFFCBBBC4)
private val outlineDark = Color(0xFF8F7E88)
private val outlineVariantDark = Color(0xFF44373F)
private val scrimDark = Color(0xFF000000)
private val inverseSurfaceDark = Color(0xFFF2E9EE)
private val inverseOnSurfaceDark = Color(0xFF382C32)
private val inversePrimaryDark = Color(0xFFBA4577)
private val surfaceDimDark = Color(0xFF191518)
private val surfaceBrightDark = Color(0xFF3D3339)
private val surfaceContainerLowestDark = Color(0xFF120F11)
private val surfaceContainerLowDark = Color(0xFF211B1F)
private val surfaceContainerDark = Color(0xFF272025)
private val surfaceContainerHighDark = Color(0xFF31292E)
private val surfaceContainerHighestDark = Color(0xFF3D3339)
private val surfaceTintDark = Color(0xFFF8B8D3)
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
