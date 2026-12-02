package com.mine.mio.core.designsystem.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class EntityCardColorTest {
    @Test
    fun `selected cards shift lightness by four points and retain the other channels`() {
        val base = Color(0xCC687383)
        val original = base.convert(ColorSpaces.Oklab)

        for ((dark, step) in listOf(false to -0.04f, true to 0.04f)) {
            val selected = selectedEntityCardColor(base, dark).convert(ColorSpaces.Oklab)
            assertEquals(original.red + step, selected.red, 0.004f)
            assertEquals(original.green, selected.green, 0.004f)
            assertEquals(original.blue, selected.blue, 0.004f)
            assertEquals(original.alpha, selected.alpha, 0.004f)
        }
    }

    @Test
    fun `lightness is clamped at the ends`() {
        assertEquals(Color.Black, selectedEntityCardColor(Color.Black, dark = false))
        assertEquals(Color.White, selectedEntityCardColor(Color.White, dark = true))
    }
}
