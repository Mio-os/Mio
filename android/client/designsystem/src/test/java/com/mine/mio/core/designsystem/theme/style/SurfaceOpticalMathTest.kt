package com.mine.mio.core.designsystem.theme.style

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.deriveLiquidGlassColors
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.deriveMonolithColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SurfaceOpticalMathTest {

    @Test
    fun monolithColorsStrictlyClampLumaForExtremeInputs() {
        val extremeLight = deriveMonolithColors(
            surfaceHigh = Color.White,
            surfaceContainer = Color.White,
            isDark = false,
        )
        assertNotEquals(Color.White, extremeLight.base)
        assertTrue("浅色母板明度越界: ${extremeLight.baseLuma}", extremeLight.baseLuma in 0.875f..0.93f)

        val dimLight = deriveMonolithColors(
            surfaceHigh = Color(0xFF444444),
            surfaceContainer = Color(0xFF555555),
            isDark = false,
        )
        assertTrue("偏暗浅色母板未抬升: ${dimLight.baseLuma}", dimLight.baseLuma in 0.875f..0.93f)

        val extremeDark = deriveMonolithColors(
            surfaceHigh = Color.Black,
            surfaceContainer = Color.Black,
            isDark = true,
        )
        assertNotEquals(Color.Black, extremeDark.base)
        assertTrue("深色母板明度越界: ${extremeDark.baseLuma}", extremeDark.baseLuma in 0.15f..0.225f)

        val brightDark = deriveMonolithColors(
            surfaceHigh = Color(0xFF999999),
            surfaceContainer = Color(0xFF888888),
            isDark = true,
        )
        assertTrue("偏亮深色母板未压回: ${brightDark.baseLuma}", brightDark.baseLuma in 0.15f..0.225f)
    }

    @Test
    fun liquidGlassColorsPinOledBlackCanvasInDarkAndCleanWhiteSheetInLight() {
        val light = deriveLiquidGlassColors(Color(0xFFF2F0E8), isDark = false)
        assertEquals(Color.White, light.sheet)
        assertTrue(light.glassBg.alpha in 0.6f..0.75f)

        val dark = deriveLiquidGlassColors(Color(0xFF2B2A27), isDark = true)
        assertEquals(Color.Black, dark.canvas)
        assertNotEquals(Color.Black, dark.sheet)
    }

    @Test
    fun continuousRoundedCornerShapeCreatesValidClosedOutlineAcrossSizes() {
        val density = Density(2f)
        val shape = ContinuousRoundedCornerShape(16.dp)
        val normal = shape.createOutline(Size(200f, 100f), LayoutDirection.Ltr, density)
        assertTrue(normal is Outline.Generic)

        val tiny = shape.createOutline(Size(10f, 10f), LayoutDirection.Rtl, density)
        assertTrue(tiny is Outline.Generic)

        val zero = ContinuousRoundedCornerShape(0.dp).createOutline(Size(100f, 100f), LayoutDirection.Ltr, density)
        assertTrue(zero is Outline.Rectangle)
    }
}
