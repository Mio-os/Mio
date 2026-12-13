package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 引擎合成契约：内置 3 包（Clean / Grain / Glass）与自定义材质包共用同一套单轨编译器与骨相拓扑合成器。
class SurfaceEnginePackTest {

    @Test
    fun `specFor 按三套内置配方与采样源索引并叠加骨相投影`() {
        val plain = SurfaceEngine(activePack = SurfacePackRecipes.Clean)
        assertEquals(
            minePlainSpecs()[SurfaceSlot.Composer],
            plain.specFor(SurfaceSlot.Composer, hasGlassBackdrop = true),
        )
        val texture = SurfaceEngine(activePack = SurfacePackRecipes.Grain)
        assertEquals(
            mineTextureSpecs()[SurfaceSlot.Composer],
            texture.specFor(SurfaceSlot.Composer, hasGlassBackdrop = true),
        )
        val glass = SurfaceEngine(activePack = SurfacePackRecipes.Glass)
        assertEquals(
            mineGlassSpecs()[SurfaceSlot.Composer],
            glass.specFor(SurfaceSlot.Composer, hasGlassBackdrop = true),
        )
        assertEquals(
            mineTextureSpecs()[SurfaceSlot.Composer],
            glass.specFor(SurfaceSlot.Composer, hasGlassBackdrop = false),
        )
    }

    @Test
    fun `specFor 全槽位一致按骨相拓扑合成透光与投影`() {
        val kit = MioStyleKits.Classic
        val engine = SurfaceEngine(activePack = SurfacePackRecipes.Glass, styleKit = kit)
        SurfaceSlot.entries.forEach { slot ->
            val expected = composeSurfaceSpec(slot, SurfacePackRecipes.Glass, hasGlassBackdrop = true, styleKit = kit)
            assertEquals(expected, engine.specFor(slot, hasGlassBackdrop = true), "槽位 $slot 合成不一致")
            assertEquals(kit.topologyFor(slot).elevation.dp, expected.elevationDp, "槽位 $slot 投影必须来自骨相拓扑")
        }
        assertEquals(6f, engine.specFor(SurfaceSlot.BottomBar, hasGlassBackdrop = false).elevationDp)
        assertEquals(3f, engine.specFor(SurfaceSlot.SnackbarSuccess, hasGlassBackdrop = false).elevationDp)
    }

    @Test
    fun `修改骨相拓扑为 Opaque 与 None 时无需特判即可自动退化为非模糊实底零投影`() {
        val flatBubbleKit = MioStyleKits.Classic.copy(
            slotTopology = MioStyleKits.Classic.slotTopology + (
                SurfaceSlot.AssistantBubble to SurfaceSlotTopology(
                    elevation = SurfaceElevation.None,
                    translucency = SurfaceTranslucency.Opaque,
                )
            ),
        )
        val engine = SurfaceEngine(activePack = SurfacePackRecipes.Glass, styleKit = flatBubbleKit)
        val spec = engine.specFor(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
        assertEquals(0f, spec.elevationDp)
        assertTrue(spec.effects.none { it is EffectSpec.Glass }, "Opaque 槽位严禁产出 Glass 模糊效果")
        assertEquals(mineTextureSpecs()[SurfaceSlot.AssistantBubble], spec)
    }

    @Test
    fun `MioStyleKits 两套内置骨相（经典简洁与沉浸悬浮）覆盖全 13 槽且未知 id 回退默认`() {
        assertEquals(2, MioStyleKits.builtIn.size)
        assertEquals(MioPageChrome.Classic, MioStyleKits.resolve(MioStyleKits.ID_CLASSIC).pageChrome)
        assertEquals(MioPageChrome.Floating, MioStyleKits.resolve(MioStyleKits.ID_FLOATING).pageChrome)
        assertEquals(SurfaceSlot.entries.toSet(), MioStyleKits.Default.slotTopology.keys)
        assertEquals(MioStyleKits.ID_CLASSIC, MioStyleKits.resolve("unknown_id").id)
    }

    @Test
    fun `自定义材质包经单轨编译器与内置包走同一合成链路`() {
        val customGlass = SurfacePackRecipe(
            id = "custom-frost",
            name = "轻透冰雾",
            baseKind = SurfaceBaseKind.Glass,
            opacity = 0.72f,
            blurPx = 24f,
            grainOpacity = 0.3f,
            borderOpacity = 0.5f,
        )
        val engine = SurfaceEngine(activePack = customGlass)
        assertTrue(engine.isGlass)
        val bubble = engine.specFor(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
        val glass = bubble.effects.single() as EffectSpec.Glass
        assertEquals(24f, glass.blurDp)
        assertEquals(0.72f, glass.tintAlpha)
        assertEquals(0.5f, bubble.stroke?.alpha)

        val composer = engine.specFor(SurfaceSlot.Composer, hasGlassBackdrop = true)
        assertEquals(18f, (composer.effects.single() as EffectSpec.Glass).blurDp)

        val bar = engine.specFor(SurfaceSlot.BottomBar, hasGlassBackdrop = true)
        assertTrue(bar.effects.none { it is EffectSpec.Glass })
        assertEquals(6f, bar.elevationDp)
    }
}
