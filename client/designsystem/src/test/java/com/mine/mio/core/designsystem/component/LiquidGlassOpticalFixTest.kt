package com.mine.mio.core.designsystem.component

import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.perceptualLuma
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassOpticalFixTest {

    @Test
    fun darkAndLightHighlightsRemainHighLuminanceWhiteWithLayeredAlpha() {
        val darkHighlight = liquidGlassHighlightColor(isDark = true)
        assertTrue(
            "Dark specular highlight must stay high-luminance white (luma=${perceptualLuma(darkHighlight)})",
            perceptualLuma(darkHighlight) > 0.85f,
        )
        assertTrue(
            "Dark highlight alpha must stay in 0.20..0.30 (actual=${darkHighlight.alpha})",
            darkHighlight.alpha in 0.20f..0.30f,
        )

        val lightHighlight = liquidGlassHighlightColor(isDark = false)
        assertTrue(
            "Light specular highlight must stay high-luminance white (luma=${perceptualLuma(lightHighlight)})",
            perceptualLuma(lightHighlight) > 0.85f,
        )
        assertTrue(
            "Light highlight alpha must stay in 0.65..0.75 (actual=${lightHighlight.alpha})",
            lightHighlight.alpha in 0.65f..0.75f,
        )
    }

    @Test
    fun darkTouchGlowRemainsHighLuminanceWhite() {
        val darkGlow = liquidGlassTouchGlowColor(isDark = true)
        assertTrue(
            "Dark touch glow must stay high-luminance white rather than #1C1C1E (luma=${perceptualLuma(darkGlow)})",
            perceptualLuma(darkGlow) > 0.85f,
        )
    }

    @Test
    fun apiFallbackHelpersRetainOpaqueTintAndVisiblePressedLens() {
        assertTrue(
            "API < 31 dark glass tint must stay >= 0.85f",
            glassNavTintAlpha(isDark = true, supportsBlur = false) >= 0.85f,
        )
        assertTrue(
            "API < 33 pressed lens fill retention must stay >= 0.80f",
            glassLensSurfaceAlphas(pressProgress = 1f, supportsLens = false).first >= 0.80f,
        )
    }

    @Test
    fun builtInPackLabelsHairlineBorderAndLegacyClassicAliasMatchContract() {
        assertEquals("液态玻璃", MioStyleKits.LiquidGlass.label)
        assertFalse(MioStyleKits.LiquidGlass.label.contains("iOS"))
        assertEquals(0.5.dp, MioStyleKits.LiquidGlass.borders.hairline)
        assertEquals("Mio 原风", MioStyleKits.Original.label)
        assertEquals(MioStyleKits.Original, MioStyleKits.resolve("mio_classic"))
    }
}
