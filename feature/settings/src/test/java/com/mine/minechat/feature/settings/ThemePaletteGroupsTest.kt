package com.mine.minechat.feature.settings

import com.mine.minechat.core.designsystem.theme.ThemeColorSlot
import com.mine.minechat.feature.settings.component.formatThemeSlotHex
import com.mine.minechat.feature.settings.component.parseThemeSlotHex
import com.mine.minechat.feature.settings.component.themePaletteGroups
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ThemePaletteGroupsTest {
    @Test
    fun `seven groups contain every stored slot once`() {
        assertEquals(listOf(5, 4, 4, 16, 4, 3, 12), themePaletteGroups.map { group ->
            group.bands.sumOf { it.colors.size }
        })
        val slots = themePaletteGroups.flatMap { it.bands }.flatMap { it.colors }.map { it.slot }
        assertEquals(ThemeColorSlot.entries.toSet(), slots.toSet())
        assertEquals(48, slots.size)
    }

    @Test
    fun `slot HEX is six RGB digits and accepts either case`() {
        assertEquals("#01A2FE", formatThemeSlotHex(0x7F01A2FEL))
        assertEquals(0x01A2FE, parseThemeSlotHex("#01a2FE"))
        assertNull(parseThemeSlotHex("#F01"))
        assertNull(parseThemeSlotHex("#FF01A2FE"))
        assertNull(parseThemeSlotHex("01A2FE"))
    }
}
