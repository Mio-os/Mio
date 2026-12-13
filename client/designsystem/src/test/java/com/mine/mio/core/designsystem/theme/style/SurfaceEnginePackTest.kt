package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.model.PageLayoutMode
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfaceStyleMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 引擎合成契约：Plain 恒落纯色包，Texture 恒落质感包，Glass 仅当槽位拓扑允许透光且采样源在位时走玻璃包；
// 投影高度严格由 MioStyleKit.slotTopology 统一合成（与桌面端 composeSurfacePack 同构）。
class SurfaceEnginePackTest {

    @Test
    fun `specFor 按三档模式与采样源索引内置包并叠加骨相投影`() {
        val plain = SurfaceEngine(mode = SurfaceStyleMode.Plain)
        assertEquals(
            surfaceSpecPack(SurfaceStyleMode.Plain)[SurfaceSlot.Composer],
            plain.specFor(SurfaceSlot.Composer, hasGlassBackdrop = true),
        )
        val texture = SurfaceEngine(mode = SurfaceStyleMode.Texture)
        assertEquals(
            surfaceSpecPack(SurfaceStyleMode.Texture)[SurfaceSlot.Composer],
            texture.specFor(SurfaceSlot.Composer, hasGlassBackdrop = true),
        )
        val glass = SurfaceEngine(mode = SurfaceStyleMode.Glass)
        assertEquals(
            surfaceSpecPack(SurfaceStyleMode.Glass)[SurfaceSlot.Composer],
            glass.specFor(SurfaceSlot.Composer, hasGlassBackdrop = true),
        )
        assertEquals(
            surfaceSpecPack(SurfaceStyleMode.Texture)[SurfaceSlot.Composer],
            glass.specFor(SurfaceSlot.Composer, hasGlassBackdrop = false),
        )
    }

    @Test
    fun `specFor 全槽位一致按骨相拓扑合成透光与投影`() {
        val kit = MioStyleKits.Default
        val engine = SurfaceEngine(mode = SurfaceStyleMode.Glass, styleKit = kit)
        SurfaceSlot.entries.forEach { slot ->
            val expected = composeSurfaceSpec(slot, SurfaceStyleMode.Glass, hasGlassBackdrop = true, styleKit = kit)
            assertEquals(expected, engine.specFor(slot, hasGlassBackdrop = true), "槽位 $slot 合成不一致")
            assertEquals(kit.topologyFor(slot).elevation.dp, expected.elevationDp, "槽位 $slot 投影必须来自骨相拓扑")
        }
        // 底栏与提示条投影由骨相拓扑直接产出
        assertEquals(6f, engine.specFor(SurfaceSlot.BottomBar, hasGlassBackdrop = false).elevationDp)
        assertEquals(3f, engine.specFor(SurfaceSlot.SnackbarSuccess, hasGlassBackdrop = false).elevationDp)
    }

    @Test
    fun `修改骨相拓扑为 Opaque 与 None 时无需特判即可自动退化为非模糊实底零投影`() {
        val flatBubbleKit = MioStyleKits.Default.copy(
            slotTopology = MioStyleKits.Default.slotTopology + (
                SurfaceSlot.AssistantBubble to SurfaceSlotTopology(
                    elevation = SurfaceElevation.None,
                    translucency = SurfaceTranslucency.Opaque,
                )
            ),
        )
        val engine = SurfaceEngine(mode = SurfaceStyleMode.Glass, styleKit = flatBubbleKit)
        val spec = engine.specFor(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
        assertEquals(0f, spec.elevationDp)
        assertTrue(spec.effects.none { it is EffectSpec.Glass }, "Opaque 槽位严禁产出 Glass 模糊效果")
        assertEquals(surfaceSpecPack(SurfaceStyleMode.Texture)[SurfaceSlot.AssistantBubble], spec)
    }

    @Test
    fun `MioStyleKits 默认骨相覆盖全部 13 槽位且未知 id 安全回退默认`() {
        assertEquals(SurfaceSlot.entries.toSet(), MioStyleKits.Default.slotTopology.keys)
        val resolved = MioStyleKits.resolve(id = "unknown_id", pageLayout = PageLayoutMode.Advanced)
        assertEquals(MioStyleKits.DEFAULT_ID, resolved.id)
        assertEquals(PageLayoutMode.Advanced, resolved.pageLayout)
    }

    @Test
    fun `自定义材质包经单轨编译器与内置包走同一合成链路`() {
        val customGlass = SurfacePackRecipe(
            id = "custom-frost",
            name = "轻透冰雾",
            baseKind = SurfaceBaseKind.Glass,
            opacity = 0.72f,
            blurPx = 24f,
            grainOpacity = 0.3f, // 玻璃基底归一后自动归零无效颗粒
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

        // Opaque 槽位（BottomBar）保持无模糊且继承骨相 6dp 投影
        val bar = engine.specFor(SurfaceSlot.BottomBar, hasGlassBackdrop = true)
        assertTrue(bar.effects.none { it is EffectSpec.Glass })
        assertEquals(6f, bar.elevationDp)
    }
}
