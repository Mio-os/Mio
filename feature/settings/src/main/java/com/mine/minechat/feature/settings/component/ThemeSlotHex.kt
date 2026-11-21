package com.mine.minechat.feature.settings.component

import java.util.Locale

private val rgbHexPattern = Regex("#[0-9A-Fa-f]{6}")

internal fun formatThemeSlotHex(argb: Long): String =
    "#" + (argb and 0xFFFFFFL).toString(16).uppercase(Locale.ROOT).padStart(6, '0')

internal fun parseThemeSlotHex(hex: String): Int? =
    if (rgbHexPattern.matches(hex)) hex.substring(1).toInt(16) else null
