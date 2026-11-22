package com.mine.minechat.core.designsystem.theme.preset

import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.PresetTheme

// 墨岩预设：极简中性石墨黑白灰阶，微冷银雾层次分明，最衬液态玻璃折射与图文阅读，覆盖 M3 全部 48 色槽（明暗各一套）
val InkstonePreset by lazy {
    PresetTheme(
        id = "inkstone",
        name = { Text(stringResource(id = R.string.theme_name_inkstone)) },
        standardLight = lightScheme,
        standardDark = darkScheme,
    )
}

private val primaryLight = Color(0xFF22252A)
private val onPrimaryLight = Color(0xFFFFFFFF)
private val primaryContainerLight = Color(0xFFDCE0E7)
private val onPrimaryContainerLight = Color(0xFF14171B)
private val secondaryLight = Color(0xFF565B64)
private val onSecondaryLight = Color(0xFFFFFFFF)
private val secondaryContainerLight = Color(0xFFEBEDF0)
private val onSecondaryContainerLight = Color(0xFF1F2328)
private val tertiaryLight = Color(0xFF5E646E)
private val onTertiaryLight = Color(0xFFFFFFFF)
private val tertiaryContainerLight = Color(0xFFCFD4DC)
private val onTertiaryContainerLight = Color(0xFF22262C)
private val errorLight = Color(0xFFB83232)
private val onErrorLight = Color(0xFFFFFFFF)
private val errorContainerLight = Color(0xFFFCDCD9)
private val onErrorContainerLight = Color(0xFF7A1212)
private val backgroundLight = Color(0xFFF8F8F9)
private val onBackgroundLight = Color(0xFF18191C)
private val surfaceLight = Color(0xFFF8F8F9)
private val onSurfaceLight = Color(0xFF18191C)
private val surfaceVariantLight = Color(0xFFE4E6EA)
private val onSurfaceVariantLight = Color(0xFF555860)
private val outlineLight = Color(0xFF8A8E96)
private val outlineVariantLight = Color(0xFFD8DAE0)
private val scrimLight = Color(0xFF000000)
private val inverseSurfaceLight = Color(0xFF2B2D32)
private val inverseOnSurfaceLight = Color(0xFFF2F3F6)
private val inversePrimaryLight = Color(0xFFE4E6EB)
private val surfaceDimLight = Color(0xFFDCDDE2)
private val surfaceBrightLight = Color(0xFFFFFFFF)
private val surfaceContainerLowestLight = Color(0xFFFFFFFF)
private val surfaceContainerLowLight = Color(0xFFF2F3F5)
private val surfaceContainerLight = Color(0xFFECEDEF)
private val surfaceContainerHighLight = Color(0xFFE5E6E9)
private val surfaceContainerHighestLight = Color(0xFFDEDFE3)
private val surfaceTintLight = Color(0xFF22252A)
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

private val primaryDark = Color(0xFFE4E6EB)
private val onPrimaryDark = Color(0xFF16181C)
private val primaryContainerDark = Color(0xFF3B3F47)
private val onPrimaryContainerDark = Color(0xFFF0F2F6)
private val secondaryDark = Color(0xFFB8BCC4)
private val onSecondaryDark = Color(0xFF23262C)
private val secondaryContainerDark = Color(0xFF2D3037)
private val onSecondaryContainerDark = Color(0xFFE0E3E8)
private val tertiaryDark = Color(0xFFA9AEB8)
private val onTertiaryDark = Color(0xFF21242A)
private val tertiaryContainerDark = Color(0xFF4B505A)
private val onTertiaryContainerDark = Color(0xFFE8EBF0)
private val errorDark = Color(0xFFFFB4AB)
private val onErrorDark = Color(0xFF690005)
private val errorContainerDark = Color(0xFF8E1F1E)
private val onErrorContainerDark = Color(0xFFFFDAD6)
private val backgroundDark = Color(0xFF131416)
private val onBackgroundDark = Color(0xFFE7E8EC)
private val surfaceDark = Color(0xFF131416)
private val onSurfaceDark = Color(0xFFE7E8EC)
private val surfaceVariantDark = Color(0xFF363940)
private val onSurfaceVariantDark = Color(0xFFB5B8C0)
private val outlineDark = Color(0xFF787C85)
private val outlineVariantDark = Color(0xFF363940)
private val scrimDark = Color(0xFF000000)
private val inverseSurfaceDark = Color(0xFFE7E8EC)
private val inverseOnSurfaceDark = Color(0xFF2B2D32)
private val inversePrimaryDark = Color(0xFF22252A)
private val surfaceDimDark = Color(0xFF131416)
private val surfaceBrightDark = Color(0xFF33363D)
private val surfaceContainerLowestDark = Color(0xFF0C0D0F)
private val surfaceContainerLowDark = Color(0xFF191B1E)
private val surfaceContainerDark = Color(0xFF1F2126)
private val surfaceContainerHighDark = Color(0xFF282B31)
private val surfaceContainerHighestDark = Color(0xFF33363D)
private val surfaceTintDark = Color(0xFFE4E6EB)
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
