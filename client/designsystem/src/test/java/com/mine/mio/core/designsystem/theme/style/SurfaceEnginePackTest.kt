package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import dev.chrisbanes.haze.blur.HazeBlurStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
    fun `MioStyleKits 四套内置骨相覆盖全 14 槽且未知 id 回退默认`() {
        assertEquals(4, MioStyleKits.builtIn.size)
        assertEquals(MioPageChrome.Classic, MioStyleKits.resolve(MioStyleKits.ID_CLASSIC).pageChrome)
        assertEquals(MioPageChrome.Floating, MioStyleKits.resolve(MioStyleKits.ID_FLOATING).pageChrome)
        assertEquals(MioPageChrome.Classic, MioStyleKits.resolve(MioStyleKits.ID_NEUMORPHISM).pageChrome)
        assertEquals(MioPageChrome.Floating, MioStyleKits.resolve(MioStyleKits.ID_LIQUID_GLASS).pageChrome)
        for (kit in MioStyleKits.builtIn) {
            assertEquals(SurfaceSlot.entries.toSet(), kit.slotTopology.keys, "骨相 ${kit.id} 必须覆盖全 14 槽")
        }
        assertEquals(MioStyleKits.ID_CLASSIC, MioStyleKits.resolve("unknown_id").id)
    }

    @Test
    fun `纯新拟态与 iOS 液态玻璃通过同一 4 通道合成器映射外阴影内阴影与方向微边`() {
        val neuEngine = SurfaceEngine(
            activePack = SurfacePackRecipes.Neumorphism,
            styleKit = MioStyleKits.Neumorphism,
        )
        assertTrue(neuEngine.isMonolith)
        assertTrue(!neuEngine.isGlass)
        val neuBubble = neuEngine.specFor(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
        assertTrue(neuBubble.effects.none { it is EffectSpec.Glass })
        assertEquals(2, neuBubble.outerShadows.size)
        assertTrue(neuBubble.innerShadows.isEmpty())
        assertTrue(neuBubble.rimStroke is RimStrokeSpec.DirectionalBevel)

        val neuCode = neuEngine.specFor(SurfaceSlot.CodeBlock, hasGlassBackdrop = true)
        assertTrue(neuCode.outerShadows.isEmpty())
        assertEquals(2, neuCode.innerShadows.size)
        assertTrue(neuCode.rimStroke is RimStrokeSpec.DirectionalBevel)

        val lgEngine = SurfaceEngine(
            activePack = SurfacePackRecipes.LiquidGlass,
            styleKit = MioStyleKits.LiquidGlass,
        )
        assertTrue(lgEngine.isGlass)
        assertTrue(lgEngine.isLiquidGlass)
        val lgPill = lgEngine.specFor(SurfaceSlot.Pill, hasGlassBackdrop = true)
        assertTrue(lgPill.effects.any { it is EffectSpec.Glass })
        assertEquals(2, lgPill.outerShadows.size)
        assertEquals(2, lgPill.innerShadows.size)

        val lgBubble = lgEngine.specFor(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
        assertTrue(lgBubble.effects.none { it is EffectSpec.Glass })
        assertEquals(1, lgBubble.outerShadows.size)
        assertTrue(lgBubble.innerShadows.isEmpty())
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

    @Test
    fun `userBubbleUsesPrimaryFill 与选区色派生按材质底色自动防同色隐身`() {
        val lg = SurfaceEngine(activePack = SurfacePackRecipes.LiquidGlass, styleKit = MioStyleKits.LiquidGlass)
        val neu = SurfaceEngine(activePack = SurfacePackRecipes.Neumorphism, styleKit = MioStyleKits.Neumorphism)
        val glass = SurfaceEngine(activePack = SurfacePackRecipes.Glass, styleKit = MioStyleKits.Classic)

        assertTrue(lg.userBubbleUsesPrimaryFill)
        assertTrue(!neu.userBubbleUsesPrimaryFill)
        assertTrue(!glass.userBubbleUsesPrimaryFill)

        for (preset in com.mine.mio.core.designsystem.theme.PresetThemes) {
            for (dark in listOf(false, true)) {
                val scheme = preset.getColorScheme(dark)
                val accentSel = resolveBubbleTextSelectionColors(scheme, usesPrimaryFill = true)
                val neutralSel = resolveBubbleTextSelectionColors(scheme, usesPrimaryFill = false)
                assertEquals(scheme.onPrimary, accentSel.handleColor)
                assertEquals(scheme.onPrimary.red, accentSel.backgroundColor.red)
                assertEquals(scheme.onPrimary.green, accentSel.backgroundColor.green)
                assertEquals(scheme.onPrimary.blue, accentSel.backgroundColor.blue)
                assertTrue(accentSel.handleColor != scheme.primary)
                assertEquals(scheme.primary, neutralSel.handleColor)
            }
        }
    }

    @Test
    fun `SurfaceOpticalProfile 按声明式通道特征自动推导图层隔离且动态注册 StyleKit 自动同步默认材质`() {
        val flatSolid = SurfaceStyle(fill = SurfaceFill.Solid(Color.White))
        val flatProfile = flatSolid.opticalProfile()
        assertTrue(flatProfile.isPositionInvariant)
        assertEquals(0, flatProfile.blurShadowLayerCount)
        assertFalse(flatProfile.benefitsFromIsolatedContentLayer)

        val multiShadowCustom = SurfaceStyle(
            fill = SurfaceFill.Solid(Color.Gray),
            outerShadows = listOf(SurfaceShadowLayer(radius = 12.dp, color = Color.Black)),
            innerShadows = listOf(SurfaceShadowLayer(radius = 6.dp, color = Color.White)),
        )
        val heavyProfile = multiShadowCustom.opticalProfile()
        assertTrue(heavyProfile.isPositionInvariant)
        assertEquals(2, heavyProfile.blurShadowLayerCount)
        assertTrue(heavyProfile.benefitsFromIsolatedContentLayer)

        val glassStyle = SurfaceStyle(fill = SurfaceFill.Glass(Color.White, 16.dp, HazeBlurStyle {}))
        assertFalse(glassStyle.opticalProfile().isPositionInvariant)

        // 四角非对称 shapeFor 自动响应 Circular 与 Squircle 曲率；toMaterialShapes 保持 RoundedCornerShape 硬件快路径
        assertTrue(MioStyleKits.Classic.shapes.shapeFor(16.dp, 6.dp, 16.dp, 16.dp) is RoundedCornerShape)
        assertTrue(MioStyleKits.LiquidGlass.shapes.shapeFor(16.dp, 6.dp, 16.dp, 16.dp) is ContinuousRoundedCornerShape)
        assertTrue(MioStyleKits.LiquidGlass.shapes.toMaterialShapes().medium is RoundedCornerShape)

        // 动态注册用户自定义 MioStyleKit 后，resolve 与 defaultForStyleKit 零硬编码同步生效
        val importedKit = MioStyleKits.Classic.copy(
            id = "user_imported_crystal_v1",
            label = "用户导入水晶",
            surfaceCapabilities = MioStyleSurfaceCapabilities(
                defaultPresetId = SurfacePackRecipes.ID_LIQUID_GLASS,
                supportedKinds = listOf(SurfaceBaseKind.LiquidGlass, SurfaceBaseKind.Solid),
            ),
        )
        MioStyleKits.register(importedKit)
        assertEquals("user_imported_crystal_v1", MioStyleKits.resolve("user_imported_crystal_v1").id)
        assertEquals(SurfacePackRecipes.LiquidGlass, SurfacePackRecipes.defaultForStyleKit("user_imported_crystal_v1"))

        // 导航轨透光与水滴折射透镜对所有支持模糊与光学透镜的玻璃基底（Glass 与 LiquidGlass）统一生效，非玻璃基底关闭
        val classicSolid = SurfaceEngine(SurfacePackRecipes.Clean, MioStyleKits.Classic)
        assertFalse(classicSolid.navUsesGlass)
        assertFalse(classicSolid.navUsesChromaticLens)

        val floatingGlass = SurfaceEngine(SurfacePackRecipes.Glass, MioStyleKits.Floating)
        assertTrue(floatingGlass.navUsesGlass)
        assertTrue(floatingGlass.navUsesChromaticLens)

        val liquidCrystal = SurfaceEngine(SurfacePackRecipes.LiquidGlass, MioStyleKits.LiquidGlass)
        assertTrue(liquidCrystal.navUsesGlass)
        assertTrue(liquidCrystal.navUsesChromaticLens)
    }
}
