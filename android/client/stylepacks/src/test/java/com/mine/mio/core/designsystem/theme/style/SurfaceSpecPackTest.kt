package com.mine.mio.core.designsystem.theme.style

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import dev.chrisbanes.haze.blur.HazeBlurStyle
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 4 套内置 StylePack 21 槽编译产物与 untinted 隐身契约测试
class SurfaceSpecPackTest {

    @BeforeEach
    fun setUp() = initStylePacksBootstrap()

    @AfterEach
    fun tearDown() = StyleSystemBootstrap.resetForTest()

    private val baseInput = buildPresetBaseColorInput(presetIndex = 0, isDark = false)

    private fun resolvePack(pack: StylePack, allowGlass: Boolean = true): ResolvedStylePack =
        StyleResolver.resolve(
            pack = pack,
            rawTuning = emptyMap(),
            baseInput = baseInput,
            allowGlass = allowGlass,
        )

    @Test
    fun `四套内置包 21 槽全在册`() {
        val all = SurfaceSlot.entries.toSet()
        assertEquals(21, all.size)
        for (pack in StylePackRegistry.builtIn) {
            val resolved = resolvePack(pack)
            assertEquals(all, resolved.compiledSurface.glassAllowedSlots.slots.keys, "${pack.id} glassAllowedSlots")
            assertEquals(all, resolved.compiledSurface.opaqueFallbackSlots.slots.keys, "${pack.id} opaqueFallbackSlots")
        }
    }

    @Test
    fun `Mio原风玻璃态与降级颗粒态规格一致对齐`() {
        val resolved = resolvePack(MioOriginalPack, allowGlass = true)
        val glass = resolved.compiledSurface.glassAllowedSlots
        val fallback = resolved.compiledSurface.opaqueFallbackSlots

        val bubbleGlass = glass[SurfaceSlot.AssistantBubble]
        assertEquals(FillSpec.None, bubbleGlass.fill)
        val effect = bubbleGlass.effects.single() as EffectSpec.Glass
        assertEquals(16f, effect.blurDp)
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), effect.tint)
        assertEquals(1f, bubbleGlass.stroke?.widthDp)
        assertEquals(ColorSpec.GlassBorder, bubbleGlass.stroke?.color)
        assertEquals(0f, bubbleGlass.elevationDp)

        val composer = glass[SurfaceSlot.Composer]
        assertEquals(12f, (composer.effects.single() as EffectSpec.Glass).blurDp)

        val bubbleFallback = fallback[SurfaceSlot.AssistantBubble]
        val blend = (bubbleFallback.fill as FillSpec.Solid).color as ColorSpec.Blend
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.Background), blend.base)
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), blend.overlay)
        val grain = bubbleFallback.effects.single() as EffectSpec.Grain
        assertEquals(0.2f, grain.alpha)
        assertEquals(GrainTextures.softNoise, grain.texture)
        assertEquals(1f, bubbleFallback.stroke?.widthDp)
        assertEquals(ColorSpec.GlassBorder, bubbleFallback.stroke?.color)

        val sameSlots = listOf(
            SurfaceSlot.SnackbarSuccess,
            SurfaceSlot.SnackbarError,
            SurfaceSlot.BottomBar,
            SurfaceSlot.FoldedBoxDialog,
        )
        for (slot in sameSlots) {
            assertEquals(glass[slot], fallback[slot], "$slot 玻璃态与降级态必须同配")
        }
    }

    @Test
    fun `气泡关闭 untinted - 4 通道与自定义Modifier全部清零隐身`() {
        val glassStyle = SurfaceStyle(
            fill = SurfaceFill.Glass(Color.White, 16.dp, HazeBlurStyle {}),
            stroke = SurfaceStroke(1.dp, Color.Gray),
            elevation = 3.dp,
            outerShadows = listOf(SurfaceShadowLayer(radius = 12.dp, color = Color.Black)),
            innerShadows = listOf(SurfaceShadowLayer(radius = 8.dp, color = Color.White)),
            rimStroke = SurfaceRimStroke.DirectionalBevel(1.dp, Color.White, Color.Black),
            customModifier = { this },
        )
        val hidden = glassStyle.untinted()
        assertEquals(SurfaceFill.Solid(Color.Transparent), hidden.fill)
        assertNull(hidden.stroke)
        assertEquals(0.dp, hidden.elevation)
        assertTrue(hidden.outerShadows.isEmpty())
        assertTrue(hidden.innerShadows.isEmpty())
        assertNull(hidden.rimStroke)
        assertNull(hidden.customModifier)
    }
}
