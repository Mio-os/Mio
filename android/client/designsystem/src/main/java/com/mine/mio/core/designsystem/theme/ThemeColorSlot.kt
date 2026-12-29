package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

// 自定义主题「冻结产物」的扁平化格式槽位数（ColorScheme ↔ 48 槽 ARGB Long 列表）
const val ColorSchemeArgbSize = 48

// Explicit indexes are the persisted custom-theme format.
enum class ThemeColorSlot(val argbIndex: Int, val read: (ColorScheme) -> Color) {
    Primary(0, ColorScheme::primary),
    OnPrimary(1, ColorScheme::onPrimary),
    PrimaryContainer(2, ColorScheme::primaryContainer),
    OnPrimaryContainer(3, ColorScheme::onPrimaryContainer),
    InversePrimary(4, ColorScheme::inversePrimary),
    Secondary(5, ColorScheme::secondary),
    OnSecondary(6, ColorScheme::onSecondary),
    SecondaryContainer(7, ColorScheme::secondaryContainer),
    OnSecondaryContainer(8, ColorScheme::onSecondaryContainer),
    Tertiary(9, ColorScheme::tertiary),
    OnTertiary(10, ColorScheme::onTertiary),
    TertiaryContainer(11, ColorScheme::tertiaryContainer),
    OnTertiaryContainer(12, ColorScheme::onTertiaryContainer),
    Background(13, ColorScheme::background),
    OnBackground(14, ColorScheme::onBackground),
    Surface(15, ColorScheme::surface),
    OnSurface(16, ColorScheme::onSurface),
    SurfaceVariant(17, ColorScheme::surfaceVariant),
    OnSurfaceVariant(18, ColorScheme::onSurfaceVariant),
    SurfaceTint(19, ColorScheme::surfaceTint),
    InverseSurface(20, ColorScheme::inverseSurface),
    InverseOnSurface(21, ColorScheme::inverseOnSurface),
    Error(22, ColorScheme::error),
    OnError(23, ColorScheme::onError),
    ErrorContainer(24, ColorScheme::errorContainer),
    OnErrorContainer(25, ColorScheme::onErrorContainer),
    Outline(26, ColorScheme::outline),
    OutlineVariant(27, ColorScheme::outlineVariant),
    Scrim(28, ColorScheme::scrim),
    SurfaceBright(29, ColorScheme::surfaceBright),
    SurfaceDim(30, ColorScheme::surfaceDim),
    SurfaceContainer(31, ColorScheme::surfaceContainer),
    SurfaceContainerHigh(32, ColorScheme::surfaceContainerHigh),
    SurfaceContainerHighest(33, ColorScheme::surfaceContainerHighest),
    SurfaceContainerLow(34, ColorScheme::surfaceContainerLow),
    SurfaceContainerLowest(35, ColorScheme::surfaceContainerLowest),
    PrimaryFixed(36, ColorScheme::primaryFixed),
    PrimaryFixedDim(37, ColorScheme::primaryFixedDim),
    OnPrimaryFixed(38, ColorScheme::onPrimaryFixed),
    OnPrimaryFixedVariant(39, ColorScheme::onPrimaryFixedVariant),
    SecondaryFixed(40, ColorScheme::secondaryFixed),
    SecondaryFixedDim(41, ColorScheme::secondaryFixedDim),
    OnSecondaryFixed(42, ColorScheme::onSecondaryFixed),
    OnSecondaryFixedVariant(43, ColorScheme::onSecondaryFixedVariant),
    TertiaryFixed(44, ColorScheme::tertiaryFixed),
    TertiaryFixedDim(45, ColorScheme::tertiaryFixedDim),
    OnTertiaryFixed(46, ColorScheme::onTertiaryFixed),
    OnTertiaryFixedVariant(47, ColorScheme::onTertiaryFixedVariant),
}
