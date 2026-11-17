package com.mine.minechat.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

// 自定义主题「冻结产物」的扁平化格式：ColorScheme ↔ 48 槽 ARGB Long 列表，
// 保存时一次性生成持久化，渲染端反扁平化直读
const val ColorSchemeArgbSize = 48

// Color 存成无符号 32 位正 Long（JSON 里可读，避开 Int 符号位）
private fun Color.toArgbLong(): Long = toArgb().toLong() and 0xFFFFFFFFL

// ColorScheme → 48 槽 ARGB Long 列表
private val slotsByArgbIndex = ThemeColorSlot.entries.sortedBy(ThemeColorSlot::argbIndex)

fun ColorScheme.toArgbList(): List<Long> = slotsByArgbIndex.map { it.read(this).toArgbLong() }

// 48 槽 ARGB Long 列表 → ColorScheme（逆运算；数量不符视为损坏产物，直接抛错）
fun colorSchemeFromArgbList(argbList: List<Long>): ColorScheme {
    require(argbList.size == ColorSchemeArgbSize) {
        "ColorScheme argb list must have $ColorSchemeArgbSize slots, got ${argbList.size}"
    }
    fun color(slot: ThemeColorSlot) = Color(argbList[slot.argbIndex])
    return ColorScheme(
        primary = color(ThemeColorSlot.Primary),
        onPrimary = color(ThemeColorSlot.OnPrimary),
        primaryContainer = color(ThemeColorSlot.PrimaryContainer),
        onPrimaryContainer = color(ThemeColorSlot.OnPrimaryContainer),
        inversePrimary = color(ThemeColorSlot.InversePrimary),
        secondary = color(ThemeColorSlot.Secondary),
        onSecondary = color(ThemeColorSlot.OnSecondary),
        secondaryContainer = color(ThemeColorSlot.SecondaryContainer),
        onSecondaryContainer = color(ThemeColorSlot.OnSecondaryContainer),
        tertiary = color(ThemeColorSlot.Tertiary),
        onTertiary = color(ThemeColorSlot.OnTertiary),
        tertiaryContainer = color(ThemeColorSlot.TertiaryContainer),
        onTertiaryContainer = color(ThemeColorSlot.OnTertiaryContainer),
        background = color(ThemeColorSlot.Background),
        onBackground = color(ThemeColorSlot.OnBackground),
        surface = color(ThemeColorSlot.Surface),
        onSurface = color(ThemeColorSlot.OnSurface),
        surfaceVariant = color(ThemeColorSlot.SurfaceVariant),
        onSurfaceVariant = color(ThemeColorSlot.OnSurfaceVariant),
        surfaceTint = color(ThemeColorSlot.SurfaceTint),
        inverseSurface = color(ThemeColorSlot.InverseSurface),
        inverseOnSurface = color(ThemeColorSlot.InverseOnSurface),
        error = color(ThemeColorSlot.Error),
        onError = color(ThemeColorSlot.OnError),
        errorContainer = color(ThemeColorSlot.ErrorContainer),
        onErrorContainer = color(ThemeColorSlot.OnErrorContainer),
        outline = color(ThemeColorSlot.Outline),
        outlineVariant = color(ThemeColorSlot.OutlineVariant),
        scrim = color(ThemeColorSlot.Scrim),
        surfaceBright = color(ThemeColorSlot.SurfaceBright),
        surfaceDim = color(ThemeColorSlot.SurfaceDim),
        surfaceContainer = color(ThemeColorSlot.SurfaceContainer),
        surfaceContainerHigh = color(ThemeColorSlot.SurfaceContainerHigh),
        surfaceContainerHighest = color(ThemeColorSlot.SurfaceContainerHighest),
        surfaceContainerLow = color(ThemeColorSlot.SurfaceContainerLow),
        surfaceContainerLowest = color(ThemeColorSlot.SurfaceContainerLowest),
        primaryFixed = color(ThemeColorSlot.PrimaryFixed),
        primaryFixedDim = color(ThemeColorSlot.PrimaryFixedDim),
        onPrimaryFixed = color(ThemeColorSlot.OnPrimaryFixed),
        onPrimaryFixedVariant = color(ThemeColorSlot.OnPrimaryFixedVariant),
        secondaryFixed = color(ThemeColorSlot.SecondaryFixed),
        secondaryFixedDim = color(ThemeColorSlot.SecondaryFixedDim),
        onSecondaryFixed = color(ThemeColorSlot.OnSecondaryFixed),
        onSecondaryFixedVariant = color(ThemeColorSlot.OnSecondaryFixedVariant),
        tertiaryFixed = color(ThemeColorSlot.TertiaryFixed),
        tertiaryFixedDim = color(ThemeColorSlot.TertiaryFixedDim),
        onTertiaryFixed = color(ThemeColorSlot.OnTertiaryFixed),
        onTertiaryFixedVariant = color(ThemeColorSlot.OnTertiaryFixedVariant),
    )
}
