package com.mine.minechat.core.designsystem.theme.preset

import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.PresetTheme

// 松烟绿预设：低饱和松墨青绿 + 青瓷浅纸 / 深松炭底，辅以浅苔与烟岚蓝点缀，覆盖 M3 全部 48 色槽（明暗各一套）
val PineInkPreset by lazy {
    PresetTheme(
        id = "pine_ink",
        name = { Text(stringResource(id = R.string.theme_name_pine_ink)) },
        standardLight = lightScheme,
        standardDark = darkScheme,
    )
}

private val primaryLight = Color(0xFF2E6F5E)
private val onPrimaryLight = Color(0xFFFFFFFF)
private val primaryContainerLight = Color(0xFFD2ECE3)
private val onPrimaryContainerLight = Color(0xFF0E382C)
private val secondaryLight = Color(0xFF4D665D)
private val onSecondaryLight = Color(0xFFFFFFFF)
private val secondaryContainerLight = Color(0xFFDCE8E3)
private val onSecondaryContainerLight = Color(0xFF1E332C)
private val tertiaryLight = Color(0xFF4A6375)
private val onTertiaryLight = Color(0xFFFFFFFF)
private val tertiaryContainerLight = Color(0xFFD6E7F4)
private val onTertiaryContainerLight = Color(0xFF163042)
private val errorLight = Color(0xFFB33A3A)
private val onErrorLight = Color(0xFFFFFFFF)
private val errorContainerLight = Color(0xFFFADCD9)
private val onErrorContainerLight = Color(0xFF731818)
private val backgroundLight = Color(0xFFF6F9F7)
private val onBackgroundLight = Color(0xFF1B2420)
private val surfaceLight = Color(0xFFF6F9F7)
private val onSurfaceLight = Color(0xFF1B2420)
private val surfaceVariantLight = Color(0xFFDFE8E3)
private val onSurfaceVariantLight = Color(0xFF4B5B54)
private val outlineLight = Color(0xFF7C8D85)
private val outlineVariantLight = Color(0xFFD2DCD7)
private val scrimLight = Color(0xFF000000)
private val inverseSurfaceLight = Color(0xFF2B3430)
private val inverseOnSurfaceLight = Color(0xFFECF3EF)
private val inversePrimaryLight = Color(0xFF84CEB8)
private val surfaceDimLight = Color(0xFFD7E1DC)
private val surfaceBrightLight = Color(0xFFFFFFFF)
private val surfaceContainerLowestLight = Color(0xFFFFFFFF)
private val surfaceContainerLowLight = Color(0xFFEFF4F1)
private val surfaceContainerLight = Color(0xFFE8EFEA)
private val surfaceContainerHighLight = Color(0xFFE0E9E4)
private val surfaceContainerHighestLight = Color(0xFFD8E2DD)
private val surfaceTintLight = Color(0xFF2E6F5E)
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

private val primaryDark = Color(0xFF84CEB8)
private val onPrimaryDark = Color(0xFF0A352A)
private val primaryContainerDark = Color(0xFF1E4E41)
private val onPrimaryContainerDark = Color(0xFFCCF2E5)
private val secondaryDark = Color(0xFFB2CCC2)
private val onSecondaryDark = Color(0xFF1F342C)
private val secondaryContainerDark = Color(0xFF324840)
private val onSecondaryContainerDark = Color(0xFFD6EAE2)
private val tertiaryDark = Color(0xFFAEC8DC)
private val onTertiaryDark = Color(0xFF1A3345)
private val tertiaryContainerDark = Color(0xFF314A5C)
private val onTertiaryContainerDark = Color(0xFFD6E7F4)
private val errorDark = Color(0xFFFFB4AE)
private val onErrorDark = Color(0xFF680E10)
private val errorContainerDark = Color(0xFF8E2324)
private val onErrorContainerDark = Color(0xFFFFDAD6)
private val backgroundDark = Color(0xFF121715)
private val onBackgroundDark = Color(0xFFE3EBE7)
private val surfaceDark = Color(0xFF121715)
private val onSurfaceDark = Color(0xFFE3EBE7)
private val surfaceVariantDark = Color(0xFF36413C)
private val onSurfaceVariantDark = Color(0xFFB6C4BD)
private val outlineDark = Color(0xFF75847C)
private val outlineVariantDark = Color(0xFF36413C)
private val scrimDark = Color(0xFF000000)
private val inverseSurfaceDark = Color(0xFFE3EBE7)
private val inverseOnSurfaceDark = Color(0xFF2B3430)
private val inversePrimaryDark = Color(0xFF2E6F5E)
private val surfaceDimDark = Color(0xFF121715)
private val surfaceBrightDark = Color(0xFF2E3733)
private val surfaceContainerLowestDark = Color(0xFF0C100E)
private val surfaceContainerLowDark = Color(0xFF181E1B)
private val surfaceContainerDark = Color(0xFF1E2522)
private val surfaceContainerHighDark = Color(0xFF262E2A)
private val surfaceContainerHighestDark = Color(0xFF2E3733)
private val surfaceTintDark = Color(0xFF84CEB8)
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
