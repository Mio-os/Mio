package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.deriveLiquidGlassColors
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.deriveMonolithColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PackOpticalMathTest {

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
    fun t09_liquidGlassPreservesSkRRectMaterialShapesAndContinuousSquircleShapeFor() {
        val lgShapes = LiquidGlassPack.shapes
        assertSame(LiquidGlassPack.tokens.shapes, lgShapes)
        assertFalse(lgShapes.isSharpGeometry)

        val m3 = lgShapes.toMaterialShapes()
        assertTrue("LiquidGlass material extraSmall must stay RoundedCornerShape", m3.extraSmall is RoundedCornerShape)
        assertTrue("LiquidGlass material small must stay RoundedCornerShape", m3.small is RoundedCornerShape)
        assertTrue("LiquidGlass material medium must stay RoundedCornerShape for SkRRect fast path", m3.medium is RoundedCornerShape)
        assertTrue("LiquidGlass material large must stay RoundedCornerShape", m3.large is RoundedCornerShape)
        assertTrue("LiquidGlass material extraLarge must stay RoundedCornerShape", m3.extraLarge is RoundedCornerShape)

        val squircle1 = lgShapes.shapeFor(16.dp)
        val squircle4 = lgShapes.shapeFor(16.dp, 12.dp, 8.dp, 4.dp)
        assertTrue("LiquidGlass shapeFor(16.dp) must be ContinuousRoundedCornerShape", squircle1 is ContinuousRoundedCornerShape)
        assertTrue("LiquidGlass 4-arg shapeFor must be ContinuousRoundedCornerShape", squircle4 is ContinuousRoundedCornerShape)
        assertTrue("LiquidGlass container must be ContinuousRoundedCornerShape", lgShapes.container is ContinuousRoundedCornerShape)
        assertTrue("LiquidGlass control must be ContinuousRoundedCornerShape", lgShapes.control is ContinuousRoundedCornerShape)
        assertTrue("LiquidGlass bubble must be ContinuousRoundedCornerShape", lgShapes.bubble is ContinuousRoundedCornerShape)
        assertTrue("LiquidGlass overlay must be ContinuousRoundedCornerShape", lgShapes.overlay is ContinuousRoundedCornerShape)
        assertEquals(CircleShape, lgShapes.pill)
        assertEquals(CircleShape, lgShapes.avatar)
    }
}
