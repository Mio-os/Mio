package com.mine.minechat.core.designsystem.theme.style

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 材质系统 P1 契约：两内置包 13 槽全在册 + 关键配方逐值对拍 + 同配槽跨包一致
// （同配槽断言 = 旧 surfaceStylePack(false)/snackbar 玻璃参数位迁移后观感不变的证明）
class SurfaceSpecPackTest {

    private val glass = mineGlassSpecs()
    private val solid = mineSolidSpecs()

    @Test
    fun `两包 13 槽全在册`() {
        val all = SurfaceSlot.entries.toSet()
        assertEquals(all, glass.slots.keys)
        assertEquals(all, solid.slots.keys)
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
    fun `颗粒包 - 背景与 tint 调和底加 Grain 效果`() {
        val bubble = solid[SurfaceSlot.AssistantBubble]
        val blend = (bubble.fill as FillSpec.Solid).color as ColorSpec.Blend
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.Background), blend.base)
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), blend.overlay)
        val grain = bubble.effects.single() as EffectSpec.Grain
        assertEquals(0.2f, grain.alpha)
        assertEquals(GrainTextures.softNoise, grain.texture)
    }

    @Test
    fun `同配槽跨包一致 - snackbar 底栏 弹窗外壳`() {
        val sameSlots = listOf(
            SurfaceSlot.SnackbarSuccess, SurfaceSlot.SnackbarError,
            SurfaceSlot.BottomBar, SurfaceSlot.FoldedBoxDialog,
        )
        for (slot in sameSlots) {
            assertEquals(glass[slot], solid[slot], "$slot 两包必须同配")
        }
    }

    @Test
    fun `底栏实底不调和`() {
        val bar = solid[SurfaceSlot.BottomBar]
        assertEquals(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer), (bar.fill as FillSpec.Solid).color)
    }

    @Test
    fun `snackbar 语义双槽 - Extend 色源加描边加投影`() {
        val success = solid[SurfaceSlot.SnackbarSuccess]
        assertEquals(ColorSpec.Extend(ExtendColorSlot.Green1), (success.fill as FillSpec.Solid).color)
        assertEquals(ColorSpec.Extend(ExtendColorSlot.Green2), success.stroke?.color)
        assertTrue(success.elevationDp > 0f)
        val error = solid[SurfaceSlot.SnackbarError]
        assertEquals(ColorSpec.Extend(ExtendColorSlot.Red1), (error.fill as FillSpec.Solid).color)
    }

    @Test
    fun `选择器 - useGlass 翻包`() {
        assertEquals(glass, surfaceSpecPack(true))
        assertEquals(solid, surfaceSpecPack(false))
    }
}
