package com.mine.mio.core.designsystem.theme.preset

import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.theme.PresetTheme

// Indigo 靛蓝流光预设（Linear / Stripe 现代冷靛蓝紫，双端第 5 套内置主题）：
// 浅色走清透瓷蓝白 #F5F7FF + 靛蓝主色 #5E6AD2；深色走玄蓝夜幕 #10121F + 长春花蓝 #A5B4FC，
// 覆盖 M3 全部 48 色槽（明暗各一套）。
val IndigoPreset by lazy {
    PresetTheme(
        id = "indigo",
        name = { Text(stringResource(id = R.string.theme_name_indigo)) },
        standardLight = lightScheme,
        standardDark = darkScheme,
    )
}

private val primaryLight = Color(0xFF5E6AD2)
private val onPrimaryLight = Color(0xFFFFFFFF)
private val primaryContainerLight = Color(0xFFE0E7FF)
private val onPrimaryContainerLight = Color(0xFF1E1B4B)
private val secondaryLight = Color(0xFF4B578F)
private val onSecondaryLight = Color(0xFFFFFFFF)
private val secondaryContainerLight = Color(0xFFE5E9F8)
private val onSecondaryContainerLight = Color(0xFF272B52)
private val tertiaryLight = Color(0xFF5D4FA8)
private val onTertiaryLight = Color(0xFFFFFFFF)
private val tertiaryContainerLight = Color(0xFFC7D2FE)
private val onTertiaryContainerLight = Color(0xFF221B4D)
private val errorLight = Color(0xFFC8334A)
private val onErrorLight = Color(0xFFFFFFFF)
private val errorContainerLight = Color(0xFFFDE2E6)
private val onErrorContainerLight = Color(0xFF630D1E)
private val backgroundLight = Color(0xFFF5F7FF)
private val onBackgroundLight = Color(0xFF181A2C)
private val surfaceLight = Color(0xFFF5F7FF)
private val onSurfaceLight = Color(0xFF181A2C)
private val surfaceVariantLight = Color(0xFFE3E7F7)
private val onSurfaceVariantLight = Color(0xFF52587A)
private val outlineLight = Color(0xFF8A93BD)
private val outlineVariantLight = Color(0xFFD4DCF4)
private val scrimLight = Color(0xFF000000)
private val inverseSurfaceLight = Color(0xFF252840)
private val inverseOnSurfaceLight = Color(0xFFEEF1FC)
private val inversePrimaryLight = Color(0xFFA5B4FC)
private val surfaceDimLight = Color(0xFFD9E0F7)
private val surfaceBrightLight = Color(0xFFFFFFFF)
private val surfaceContainerLowestLight = Color(0xFFFFFFFF)
private val surfaceContainerLowLight = Color(0xFFEFF2FE)
private val surfaceContainerLight = Color(0xFFE8ECFC)
private val surfaceContainerHighLight = Color(0xFFE0E5FA)
private val surfaceContainerHighestLight = Color(0xFFD6DDF7)
private val surfaceTintLight = Color(0xFF5E6AD2)
private val primaryFixedLight = Color(0xFFE0E7FF)
private val primaryFixedDimLight = Color(0xFFA5B4FC)
private val onPrimaryFixedLight = Color(0xFF1E1B4B)
private val onPrimaryFixedVariantLight = Color(0xFF3730A3)
private val secondaryFixedLight = Color(0xFFE5E9F8)
private val secondaryFixedDimLight = Color(0xFFB8C2EC)
private val onSecondaryFixedLight = Color(0xFF272B52)
private val onSecondaryFixedVariantLight = Color(0xFF4B578F)
private val tertiaryFixedLight = Color(0xFFC7D2FE)
private val tertiaryFixedDimLight = Color(0xFFA5B4FC)
private val onTertiaryFixedLight = Color(0xFF221B4D)
private val onTertiaryFixedVariantLight = Color(0xFF4B3D8F)

private val primaryDark = Color(0xFFA5B4FC)
private val onPrimaryDark = Color(0xFF1E1B4B)
private val primaryContainerDark = Color(0xFF3730A3)
private val onPrimaryContainerDark = Color(0xFFEEF2FF)
private val secondaryDark = Color(0xFFB8C2EC)
private val onSecondaryDark = Color(0xFF1D2245)
private val secondaryContainerDark = Color(0xFF262B4D)
private val onSecondaryContainerDark = Color(0xFFDCE2FC)
private val tertiaryDark = Color(0xFFC4B5FD)
private val onTertiaryDark = Color(0xFF281952)
private val tertiaryContainerDark = Color(0xFF3E2F78)
private val onTertiaryContainerDark = Color(0xFFEDE9FE)
private val errorDark = Color(0xFFFFA8B6)
private val onErrorDark = Color(0xFF5E0F20)
private val errorContainerDark = Color(0xFF821D32)
private val onErrorContainerDark = Color(0xFFFDE2E6)
private val backgroundDark = Color(0xFF10121F)
private val onBackgroundDark = Color(0xFFECEFFC)
private val surfaceDark = Color(0xFF10121F)
private val onSurfaceDark = Color(0xFFECEFFC)
private val surfaceVariantDark = Color(0xFF32385E)
private val onSurfaceVariantDark = Color(0xFFA9B1D6)
private val outlineDark = Color(0xFF6E78AD)
private val outlineVariantDark = Color(0xFF32385E)
private val scrimDark = Color(0xFF000000)
private val inverseSurfaceDark = Color(0xFFECEFFC)
private val inverseOnSurfaceDark = Color(0xFF252840)
private val inversePrimaryDark = Color(0xFF5E6AD2)
private val surfaceDimDark = Color(0xFF10121F)
private val surfaceBrightDark = Color(0xFF2D3354)
private val surfaceContainerLowestDark = Color(0xFF0B0D17)
private val surfaceContainerLowDark = Color(0xFF16192A)
private val surfaceContainerDark = Color(0xFF1C2036)
private val surfaceContainerHighDark = Color(0xFF242945)
private val surfaceContainerHighestDark = Color(0xFF2D3354)
private val surfaceTintDark = Color(0xFFA5B4FC)
private val primaryFixedDark = Color(0xFFE0E7FF)
private val primaryFixedDimDark = Color(0xFFA5B4FC)
private val onPrimaryFixedDark = Color(0xFF1E1B4B)
private val onPrimaryFixedVariantDark = Color(0xFF3730A3)
private val secondaryFixedDark = Color(0xFFE5E9F8)
private val secondaryFixedDimDark = Color(0xFFB8C2EC)
private val onSecondaryFixedDark = Color(0xFF272B52)
private val onSecondaryFixedVariantDark = Color(0xFF4B578F)
private val tertiaryFixedDark = Color(0xFFC7D2FE)
private val tertiaryFixedDimDark = Color(0xFFA5B4FC)
private val onTertiaryFixedDark = Color(0xFF221B4D)
private val onTertiaryFixedVariantDark = Color(0xFF4B3D8F)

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
