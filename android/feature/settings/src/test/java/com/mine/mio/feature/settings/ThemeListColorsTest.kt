package com.mine.mio.feature.settings

import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.component.selectedEntityCardColor
import com.mine.mio.feature.settings.component.themeSwatchDecoration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ThemeListColorsTest {
    @Test
    fun `matching or nearby edges request an outline`() {
        val darkCard = Color(0xFF242424)
        val matching = themeSwatchDecoration(darkCard, darkCard, null, null, Color.White, false)
        val nearby = themeSwatchDecoration(darkCard, Color.White, Color(0xFF272727), null, Color.White, false)
        assertNotNull(matching.outline)
        assertNotNull(nearby.outline)
        val stroke = checkNotNull(nearby.outline)
        assertEquals(Color.White, stroke.copy(alpha = 1f))
        assertEquals(0.35f, stroke.alpha, 0.005f)
        assertNull(nearby.check)
    }

    @Test
    fun `distinct edges need no outline and the opaque center selects the check color`() {
        val lightCenter = themeSwatchDecoration(Color.Black, Color.White, null, null, Color.White, true)
        val darkCenter = themeSwatchDecoration(Color.Black, Color.White, null, null, Color.Black, true)
        assertNull(lightCenter.outline)
        assertEquals(Color.Black, lightCenter.check)
        assertEquals(Color.White, darkCenter.check)
    }

    @Test
    fun `the shifted card background can bring the same edge within the outline threshold`() {
        val normalCard = Color(0xFF303030)
        val selectedCard = selectedEntityCardColor(normalCard, dark = true)
        val edge = Color(0xFF454545)
        assertNull(themeSwatchDecoration(normalCard, edge, edge, edge, Color.White, false).outline)
        assertNotNull(themeSwatchDecoration(selectedCard, edge, edge, edge, Color.White, true).outline)
    }

    @Test
    fun `edge contrast uses the final color of overlapping translucent layers`() {
        val colors = themeSwatchDecoration(
            cardBackground = Color(0xFF323232),
            base = Color.White,
            right = Color(0xFF585858),
            bottomRight = Color.Black.copy(alpha = 0.45f),
            center = Color.White,
            selected = true,
        )
        assertNotNull(colors.outline)
    }

    @Test
    fun `a translucent light center can still need a white check`() {
        val translucentCenter = Color.White.copy(alpha = 0.10f)
        val colors = themeSwatchDecoration(
            cardBackground = Color.Black,
            base = Color.Black,
            right = null,
            bottomRight = null,
            center = translucentCenter,
            selected = true,
        )
        assertEquals(Color.White, colors.check)
    }

    @Test
    fun `the check favors the better worst contrast across a transparent center`() {
        val colors = themeSwatchDecoration(
            cardBackground = Color.Black,
            base = Color(0xFFE0E0E0),
            right = Color(0xFF404040),
            bottomRight = Color(0xFF080808).copy(alpha = 0.12f),
            center = Color.Transparent,
            selected = true,
        )
        assertEquals(Color.Black, colors.check)
    }
}
