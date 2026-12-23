package com.mine.mio.core.designsystem.theme.style

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.SurfacePackRecipes
import dev.chrisbanes.haze.blur.HazeBlurStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 五档内置材质包（Clean / Grain / Glass / Neumorphism / LiquidGlass）21 槽契约测试
class SurfaceSpecPackTest {

    private val plain = minePlainSpecs()
    private val texture = mineTextureSpecs()
    private val glass = mineGlassSpecs()
    private val monolith = mineNeumorphismSpecs()
    private val liquidGlass = mineLiquidGlassSpecs()

    @Test
    fun `五包 21 槽全在册`() {
        val all = SurfaceSlot.entries.toSet()
        assertEquals(21, all.size)
        assertEquals(all, plain.slots.keys)
        assertEquals(all, texture.slots.keys)
        assertEquals(all, glass.slots.keys)
        assertEquals(all, monolith.slots.keys)
        assertEquals(all, liquidGlass.slots.keys)
    }

    @Test
    fun `纯色包 - 零颗粒零描边`() {
        val bubble = plain[SurfaceSlot.AssistantBubble]
        assertTrue(bubble.effects.isEmpty())
        assertNull(bubble.stroke)
        val bar = plain[SurfaceSlot.BottomBar]
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), (bar.fill as FillSpec.Solid).color)
        assertTrue(bar.effects.isEmpty())
        assertNull(bar.stroke)
    }

    @Test
    fun `质感包 - 背景与 tint 调和底加 Grain 颗粒与发丝描边`() {
        val bubble = texture[SurfaceSlot.AssistantBubble]
        val blend = (bubble.fill as FillSpec.Solid).color as ColorSpec.Blend
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.Background), blend.base)
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), blend.overlay)
        val grain = bubble.effects.single() as EffectSpec.Grain
        assertEquals(0.2f, grain.alpha)
        assertEquals(GrainTextures.softNoise, grain.texture)
        assertEquals(1f, bubble.stroke?.widthDp)
        assertEquals(ColorSpec.GlassBorder, bubble.stroke?.color)
    }

    @Test
    fun `玻璃包 - 块面 16dp 输入框 12dp - Glass 效果加发丝描边零投影`() {
        val bubble = glass[SurfaceSlot.AssistantBubble]
        assertEquals(FillSpec.None, bubble.fill)
        val effect = bubble.effects.single() as EffectSpec.Glass
        assertEquals(16f, effect.blurDp)
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), effect.tint)
        assertEquals(1f, bubble.stroke?.widthDp)
        assertEquals(ColorSpec.GlassBorder, bubble.stroke?.color)
        assertEquals(0f, bubble.elevationDp)
        val composer = glass[SurfaceSlot.Composer]
        assertEquals(12f, (composer.effects.single() as EffectSpec.Glass).blurDp)
    }

    @Test
    fun `质感与玻璃包同配槽一致 - snackbar 底栏 弹窗外壳`() {
        val sameSlots = listOf(
            SurfaceSlot.SnackbarSuccess, SurfaceSlot.SnackbarError,
            SurfaceSlot.BottomBar, SurfaceSlot.FoldedBoxDialog,
        )
        for (slot in sameSlots) {
            assertEquals(glass[slot], texture[slot], "$slot 质感与玻璃包必须同配")
        }
        val bar = texture[SurfaceSlot.BottomBar]
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer), (bar.fill as FillSpec.Solid).color)
    }

    @Test
    fun `单轨编译器 - 按三套内置配方产包`() {
        assertEquals(plain, buildSurfaceSpecPack(SurfacePackRecipes.Clean, allowGlass = false))
        assertEquals(texture, buildSurfaceSpecPack(SurfacePackRecipes.Grain, allowGlass = false))
        assertEquals(glass, buildSurfaceSpecPack(SurfacePackRecipes.Glass, allowGlass = true))
    }

    @Test
    fun `气泡关闭 untinted - 4 通道全部清零隐身无描边无内外阴影`() {
        val glassStyle = SurfaceStyle(
            fill = SurfaceFill.Glass(Color.White, 16.dp, HazeBlurStyle {}),
            stroke = SurfaceStroke(1.dp, Color.Gray),
            elevation = 3.dp,
            outerShadows = listOf(SurfaceShadowLayer(radius = 12.dp, color = Color.Black)),
            innerShadows = listOf(SurfaceShadowLayer(radius = 8.dp, color = Color.White)),
            rimStroke = SurfaceRimStroke.DirectionalBevel(1.dp, Color.White, Color.Black),
        )
        val hidden = glassStyle.untinted()
        assertEquals(SurfaceFill.Solid(Color.Transparent), hidden.fill)
        assertNull(hidden.stroke)
        assertEquals(0.dp, hidden.elevation)
        assertTrue(hidden.outerShadows.isEmpty())
        assertTrue(hidden.innerShadows.isEmpty())
        assertNull(hidden.rimStroke)
    }
}
