package com.mine.minechat.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * 自定义主题「冻结产物」的扁平化格式：ColorScheme ↔ 48 槽 ARGB Long 列表。
 * 创建/编辑保存时一次性生成明暗两套色板并扁平化持久化（DataStore JSON），
 * 渲染端反扁平化直读，不再重算。槽位顺序由 [toArgbList] / [colorSchemeFromArgbList] 互为逆运算保证。
 */
const val ColorSchemeArgbSize = 48

/** Color 存成无符号 32 位正 Long（JSON 里可读，避开 Int 符号位）。 */
private fun Color.toArgbLong(): Long = toArgb().toLong() and 0xFFFFFFFFL

/** ColorScheme → 48 槽 ARGB Long 列表（顺序与 [colorSchemeFromArgbList] 严格一致）。 */
fun ColorScheme.toArgbList(): List<Long> = listOf(
    primary, onPrimary, primaryContainer, onPrimaryContainer, inversePrimary,
    secondary, onSecondary, secondaryContainer, onSecondaryContainer,
    tertiary, onTertiary, tertiaryContainer, onTertiaryContainer,
    background, onBackground, surface, onSurface, surfaceVariant, onSurfaceVariant,
    surfaceTint, inverseSurface, inverseOnSurface,
    error, onError, errorContainer, onErrorContainer,
    outline, outlineVariant, scrim,
    surfaceBright, surfaceDim, surfaceContainer, surfaceContainerHigh,
    surfaceContainerHighest, surfaceContainerLow, surfaceContainerLowest,
    primaryFixed, primaryFixedDim, onPrimaryFixed, onPrimaryFixedVariant,
    secondaryFixed, secondaryFixedDim, onSecondaryFixed, onSecondaryFixedVariant,
    tertiaryFixed, tertiaryFixedDim, onTertiaryFixed, onTertiaryFixedVariant,
).map { it.toArgbLong() }

/** 48 槽 ARGB Long 列表 → ColorScheme（[toArgbList] 的逆运算；数量不符视为损坏产物，直接抛错）。 */
fun colorSchemeFromArgbList(argbList: List<Long>): ColorScheme {
    require(argbList.size == ColorSchemeArgbSize) {
        "ColorScheme argb list must have $ColorSchemeArgbSize slots, got ${argbList.size}"
    }
    return ColorScheme(
        primary = Color(argbList[0]),
        onPrimary = Color(argbList[1]),
        primaryContainer = Color(argbList[2]),
        onPrimaryContainer = Color(argbList[3]),
        inversePrimary = Color(argbList[4]),
        secondary = Color(argbList[5]),
        onSecondary = Color(argbList[6]),
        secondaryContainer = Color(argbList[7]),
        onSecondaryContainer = Color(argbList[8]),
        tertiary = Color(argbList[9]),
        onTertiary = Color(argbList[10]),
        tertiaryContainer = Color(argbList[11]),
        onTertiaryContainer = Color(argbList[12]),
        background = Color(argbList[13]),
        onBackground = Color(argbList[14]),
        surface = Color(argbList[15]),
        onSurface = Color(argbList[16]),
        surfaceVariant = Color(argbList[17]),
        onSurfaceVariant = Color(argbList[18]),
        surfaceTint = Color(argbList[19]),
        inverseSurface = Color(argbList[20]),
        inverseOnSurface = Color(argbList[21]),
        error = Color(argbList[22]),
        onError = Color(argbList[23]),
        errorContainer = Color(argbList[24]),
        onErrorContainer = Color(argbList[25]),
        outline = Color(argbList[26]),
        outlineVariant = Color(argbList[27]),
        scrim = Color(argbList[28]),
        surfaceBright = Color(argbList[29]),
        surfaceDim = Color(argbList[30]),
        surfaceContainer = Color(argbList[31]),
        surfaceContainerHigh = Color(argbList[32]),
        surfaceContainerHighest = Color(argbList[33]),
        surfaceContainerLow = Color(argbList[34]),
        surfaceContainerLowest = Color(argbList[35]),
        primaryFixed = Color(argbList[36]),
        primaryFixedDim = Color(argbList[37]),
        onPrimaryFixed = Color(argbList[38]),
        onPrimaryFixedVariant = Color(argbList[39]),
        secondaryFixed = Color(argbList[40]),
        secondaryFixedDim = Color(argbList[41]),
        onSecondaryFixed = Color(argbList[42]),
        onSecondaryFixedVariant = Color(argbList[43]),
        tertiaryFixed = Color(argbList[44]),
        tertiaryFixedDim = Color(argbList[45]),
        onTertiaryFixed = Color(argbList[46]),
        onTertiaryFixedVariant = Color(argbList[47]),
    )
}
