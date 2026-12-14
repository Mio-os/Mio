package com.mine.mio.core.designsystem.theme.preset

import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.theme.PresetTheme

// Holst 暮紫烟粉预设（双端同步替代旧马卡龙）：
// 取自深暮紫 #4A355E → 烟紫 #6D5284 → 雾罗兰 #8D73A8 → 灰薰衣 #B39CCB → 干枯玫瑰 #D1B6C7 → 藕荷粉 #E8CED6 → 雾粉白 #F1EEF2，
// 覆盖 M3 全部 48 色槽（明暗各一套），兼顾丝绒氛围与正文可读对比度。
val HolstPreset by lazy {
    PresetTheme(
        id = "holst",
        name = { Text(stringResource(id = R.string.theme_name_holst)) },
        standardLight = lightScheme,
        standardDark = darkScheme,
    )
}

private val primaryLight = Color(0xFF6D5284)
private val onPrimaryLight = Color(0xFFFFFFFF)
private val primaryContainerLight = Color(0xFFE8CED6)
private val onPrimaryContainerLight = Color(0xFF4A355E)
private val secondaryLight = Color(0xFF7A5E8F)
private val onSecondaryLight = Color(0xFFFFFFFF)
private val secondaryContainerLight = Color(0xFFDDD2E6)
private val onSecondaryContainerLight = Color(0xFF3C2B4D)
private val tertiaryLight = Color(0xFF8E5F74)
private val onTertiaryLight = Color(0xFFFFFFFF)
private val tertiaryContainerLight = Color(0xFFD1B6C7)
private val onTertiaryContainerLight = Color(0xFF3E2434)
private val errorLight = Color(0xFFB83B5E)
private val onErrorLight = Color(0xFFFFFFFF)
private val errorContainerLight = Color(0xFFFADBE4)
private val onErrorContainerLight = Color(0xFF63142C)
private val backgroundLight = Color(0xFFF9F6FA)
private val onBackgroundLight = Color(0xFF271D31)
private val surfaceLight = Color(0xFFF9F6FA)
private val onSurfaceLight = Color(0xFF271D31)
private val surfaceVariantLight = Color(0xFFEDE5F0)
private val onSurfaceVariantLight = Color(0xFF655475)
private val outlineLight = Color(0xFF9F8EB0)
private val outlineVariantLight = Color(0xFFDDD3E3)
private val scrimLight = Color(0xFF000000)
private val inverseSurfaceLight = Color(0xFF352841)
private val inverseOnSurfaceLight = Color(0xFFF5EFF7)
private val inversePrimaryLight = Color(0xFFD1B6C7)
private val surfaceDimLight = Color(0xFFE4DBE8)
private val surfaceBrightLight = Color(0xFFFFFFFF)
private val surfaceContainerLowestLight = Color(0xFFFFFFFF)
private val surfaceContainerLowLight = Color(0xFFF5F1F6)
private val surfaceContainerLight = Color(0xFFF1EEF2)
private val surfaceContainerHighLight = Color(0xFFEAE3EC)
private val surfaceContainerHighestLight = Color(0xFFE2D8E6)
private val surfaceTintLight = Color(0xFF6D5284)
private val primaryFixedLight = Color(0xFFE8CED6)
private val primaryFixedDimLight = Color(0xFFD1B6C7)
private val onPrimaryFixedLight = Color(0xFF4A355E)
private val onPrimaryFixedVariantLight = Color(0xFF6D5284)
private val secondaryFixedLight = Color(0xFFDDD2E6)
private val secondaryFixedDimLight = Color(0xFFB39CCB)
private val onSecondaryFixedLight = Color(0xFF3C2B4D)
private val onSecondaryFixedVariantLight = Color(0xFF655475)
private val tertiaryFixedLight = Color(0xFFD1B6C7)
private val tertiaryFixedDimLight = Color(0xFFBA99AD)
private val onTertiaryFixedLight = Color(0xFF3E2434)
private val onTertiaryFixedVariantLight = Color(0xFF634054)

private val primaryDark = Color(0xFFD1B6C7)
private val onPrimaryDark = Color(0xFF332142)
private val primaryContainerDark = Color(0xFF4A355E)
private val onPrimaryContainerDark = Color(0xFFF1EEF2)
private val secondaryDark = Color(0xFFB39CCB)
private val onSecondaryDark = Color(0xFF2D1D3D)
private val secondaryContainerDark = Color(0xFF3D2D4E)
private val onSecondaryContainerDark = Color(0xFFE8CED6)
private val tertiaryDark = Color(0xFFE8CED6)
private val onTertiaryDark = Color(0xFF3E2434)
private val tertiaryContainerDark = Color(0xFF593C4F)
private val onTertiaryContainerDark = Color(0xFFF7E8EE)
private val errorDark = Color(0xFFFFB2C4)
private val onErrorDark = Color(0xFF5D1229)
private val errorContainerDark = Color(0xFF7F223D)
private val onErrorContainerDark = Color(0xFFFADBE4)
private val backgroundDark = Color(0xFF18131E)
private val onBackgroundDark = Color(0xFFF1EEF2)
private val surfaceDark = Color(0xFF18131E)
private val onSurfaceDark = Color(0xFFF1EEF2)
private val surfaceVariantDark = Color(0xFF473858)
private val onSurfaceVariantDark = Color(0xFFC4B6CE)
private val outlineDark = Color(0xFF8D73A8)
private val outlineVariantDark = Color(0xFF473858)
private val scrimDark = Color(0xFF000000)
private val inverseSurfaceDark = Color(0xFFF1EEF2)
private val inverseOnSurfaceDark = Color(0xFF352841)
private val inversePrimaryDark = Color(0xFF6D5284)
private val surfaceDimDark = Color(0xFF18131E)
private val surfaceBrightDark = Color(0xFF3C304A)
private val surfaceContainerLowestDark = Color(0xFF120E17)
private val surfaceContainerLowDark = Color(0xFF201928)
private val surfaceContainerDark = Color(0xFF271F31)
private val surfaceContainerHighDark = Color(0xFF31273D)
private val surfaceContainerHighestDark = Color(0xFF3C304A)
private val surfaceTintDark = Color(0xFFD1B6C7)
private val primaryFixedDark = Color(0xFFE8CED6)
private val primaryFixedDimDark = Color(0xFFD1B6C7)
private val onPrimaryFixedDark = Color(0xFF4A355E)
private val onPrimaryFixedVariantDark = Color(0xFF6D5284)
private val secondaryFixedDark = Color(0xFFDDD2E6)
private val secondaryFixedDimDark = Color(0xFFB39CCB)
private val onSecondaryFixedDark = Color(0xFF3C2B4D)
private val onSecondaryFixedVariantDark = Color(0xFF655475)
private val tertiaryFixedDark = Color(0xFFD1B6C7)
private val tertiaryFixedDimDark = Color(0xFFBA99AD)
private val onTertiaryFixedDark = Color(0xFF3E2434)
private val onTertiaryFixedVariantDark = Color(0xFF634054)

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
