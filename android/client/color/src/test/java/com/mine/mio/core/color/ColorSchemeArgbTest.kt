package com.mine.mio.core.color

import androidx.compose.ui.graphics.toArgb
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ColorSchemeArgbTest {
    @Test
    fun `stored ARGB order and alpha round trip`() {
        val legacyRoles = listOf(
            "primary",
            "onPrimary",
            "primaryContainer",
            "onPrimaryContainer",
            "inversePrimary",
            "secondary",
            "onSecondary",
            "secondaryContainer",
            "onSecondaryContainer",
            "tertiary",
            "onTertiary",
            "tertiaryContainer",
            "onTertiaryContainer",
            "background",
            "onBackground",
            "surface",
            "onSurface",
            "surfaceVariant",
            "onSurfaceVariant",
            "surfaceTint",
            "inverseSurface",
            "inverseOnSurface",
            "error",
            "onError",
            "errorContainer",
            "onErrorContainer",
            "outline",
            "outlineVariant",
            "scrim",
            "surfaceBright",
            "surfaceDim",
            "surfaceContainer",
            "surfaceContainerHigh",
            "surfaceContainerHighest",
            "surfaceContainerLow",
            "surfaceContainerLowest",
            "primaryFixed",
            "primaryFixedDim",
            "onPrimaryFixed",
            "onPrimaryFixedVariant",
            "secondaryFixed",
            "secondaryFixedDim",
            "onSecondaryFixed",
            "onSecondaryFixedVariant",
            "tertiaryFixed",
            "tertiaryFixedDim",
            "onTertiaryFixed",
            "onTertiaryFixedVariant",
        )
        val argb = List(48) { index -> 0x7F102030L + 0x01010101L * index }
        val scheme = colorSchemeFromArgbList(argb)
        assertEquals(legacyRoles, ThemeColorSlot.entries.sortedBy { it.argbIndex }.map { slot ->
            slot.name.replaceFirstChar(Char::lowercase)
        })
        assertEquals(argb, scheme.toArgbList())
        assertEquals(argb[0].toInt(), scheme.primary.toArgb())
        assertEquals(argb[19].toInt(), scheme.surfaceTint.toArgb())
        assertEquals(argb[47].toInt(), scheme.onTertiaryFixedVariant.toArgb())
    }
}
