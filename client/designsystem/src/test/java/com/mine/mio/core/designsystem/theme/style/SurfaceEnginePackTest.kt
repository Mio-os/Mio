package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 引擎合成契约：内置 6 包（Clean / Grain / Glass / Neumorphism / LiquidGlass / Tonal）与自定义材质包共用同一套单轨编译器与骨相拓扑合成器。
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
        val kit = MioStyleKits.Original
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
        val flatBubbleKit = MioStyleKits.Original.copy(
            slotTopology = MioStyleKits.Original.slotTopology + (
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
    fun `MioStyleKits 四套内置骨相覆盖全 21 槽且旧 id 与未知 id 回退默认`() {
        assertEquals(4, MioStyleKits.builtIn.size)
        assertEquals(MioPageChrome.Floating, MioStyleKits.resolve(MioStyleKits.ID_FLOATING).pageChrome)
        assertEquals(MioPageChrome.Classic, MioStyleKits.resolve(MioStyleKits.ID_NEUMORPHISM).pageChrome)
        assertEquals(MioPageChrome.Floating, MioStyleKits.resolve(MioStyleKits.ID_LIQUID_GLASS).pageChrome)
        assertEquals(MioPageChrome.Expressive, MioStyleKits.resolve(MioStyleKits.ID_M3E).pageChrome)
        for (kit in MioStyleKits.builtIn) {
            assertEquals(SurfaceSlot.entries.toSet(), kit.slotTopology.keys, "骨相 ${kit.id} 必须覆盖全 21 槽")
        }
        assertEquals(MioStyleKits.ID_FLOATING, MioStyleKits.resolve("mio_classic").id)
        assertEquals(MioStyleKits.ID_FLOATING, MioStyleKits.resolve("unknown_id").id)
    }

    @Test
    fun `纯新拟态与液态玻璃通过同一 4 通道合成器映射外阴影内阴影与方向微边`() {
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
        assertTrue(lgEngine.usesChromaticNavLens)
        val lgPill = lgEngine.specFor(SurfaceSlot.Pill, hasGlassBackdrop = true)
        assertTrue(lgPill.effects.any { it is EffectSpec.Glass })
        assertEquals(2, lgPill.outerShadows.size)
        assertEquals(
            listOf(ColorSpec.LiquidGlassShadowIslandPrimary, ColorSpec.LiquidGlassShadowIslandSecondary),
            lgPill.outerShadows.map { it.color },
        )
        assertEquals(2, lgPill.innerShadows.size)

        val lgBubble = lgEngine.specFor(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
        assertTrue(lgBubble.effects.none { it is EffectSpec.Glass })
        assertEquals(1, lgBubble.outerShadows.size)
        assertEquals(ColorSpec.LiquidGlassShadowCard, lgBubble.outerShadows.single().color)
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
        val glass = SurfaceEngine(activePack = SurfacePackRecipes.Glass, styleKit = MioStyleKits.Original)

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
    fun `动态注册 StyleKit 自动同步默认材质且玻璃导航轨能力引脚对齐`() {
        // 四角非对称 shapeFor 自动响应 Circular 与 Squircle 曲率；toMaterialShapes 保持 RoundedCornerShape 硬件快路径
        assertTrue(MioStyleKits.Original.shapes.shapeFor(16.dp, 6.dp, 16.dp, 16.dp) is RoundedCornerShape)
        assertTrue(MioStyleKits.LiquidGlass.shapes.shapeFor(16.dp, 6.dp, 16.dp, 16.dp) is ContinuousRoundedCornerShape)
        assertTrue(MioStyleKits.LiquidGlass.shapes.toMaterialShapes().medium is RoundedCornerShape)

        // 动态注册用户自定义 MioStyleKit 后，resolve 与 defaultForStyleKit 零硬编码同步生效
        val importedKit = MioStyleKits.Original.copy(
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

        // 导航轨透光遵循 Route A/B：仅支持模糊且骨相为 LiveContent 时启用玻璃导航轨；折射透镜还要求基底具备光学透镜引脚
        val originalSolid = SurfaceEngine(SurfacePackRecipes.Clean, MioStyleKits.Original)
        assertFalse(originalSolid.navUsesGlass)
        assertFalse(originalSolid.navUsesChromaticLens)

        val floatingGlass = SurfaceEngine(SurfacePackRecipes.Glass, MioStyleKits.Floating)
        assertFalse(floatingGlass.navUsesGlass)
        assertFalse(floatingGlass.navUsesChromaticLens)

        val liquidOnOriginal = SurfaceEngine(SurfacePackRecipes.LiquidGlass, MioStyleKits.Original)
        assertFalse(liquidOnOriginal.navUsesGlass)
        assertFalse(liquidOnOriginal.navUsesChromaticLens)

        val liquidCrystal = SurfaceEngine(SurfacePackRecipes.LiquidGlass, MioStyleKits.LiquidGlass)
        assertTrue(liquidCrystal.navUsesGlass)
        assertTrue(liquidCrystal.navUsesChromaticLens)
    }

    @Test
    fun `Tonal 材质包覆盖全 21 槽且零模糊零颗粒零混色`() {
        val pack = buildSurfaceSpecPack(SurfacePackRecipes.Tonal, allowGlass = true)
        assertEquals(pack, mineTonalSpecs())
        assertEquals(SurfaceSlot.entries.toSet(), pack.slots.keys)

        SurfaceSlot.entries.forEach { slot ->
            val spec = pack[slot]
            assertTrue(spec.effects.none { it is EffectSpec.Glass }, "Tonal 槽位 $slot 严禁包含 Glass")
            assertTrue(spec.effects.none { it is EffectSpec.Grain }, "Tonal 槽位 $slot 严禁包含 Grain")
            val fill = spec.fill as FillSpec.Solid
            assertFalse(fill.color is ColorSpec.Blend, "Tonal 槽位 $slot 严禁使用 ColorSpec.Blend")
            assertEquals(1f, fill.alpha, "Tonal 槽位 $slot 必须保持满不透明")
            assertNull(spec.stroke, "Tonal 槽位 $slot 严禁发丝描边")
        }

        val expectedSchemeSlots = mapOf(
            SurfaceSlot.Card to SchemeColorSlot.SurfaceContainerLowest,
            SurfaceSlot.CardSelected to SchemeColorSlot.SecondaryContainer,
            SurfaceSlot.AssistantBubble to SchemeColorSlot.SurfaceContainerHigh,
            SurfaceSlot.UserBubble to SchemeColorSlot.PrimaryContainer,
            SurfaceSlot.Composer to SchemeColorSlot.SurfaceContainerHighest,
            SurfaceSlot.BottomBar to SchemeColorSlot.SurfaceContainerHigh,
            SurfaceSlot.DialogSurface to SchemeColorSlot.SurfaceContainerHigh,
            SurfaceSlot.Thinking to SchemeColorSlot.SurfaceContainer,
            SurfaceSlot.CodeBlock to SchemeColorSlot.SurfaceContainer,
            SurfaceSlot.ControlInset to SchemeColorSlot.SurfaceContainer,
            SurfaceSlot.DialogInset to SchemeColorSlot.SurfaceContainer,
            SurfaceSlot.Badge to SchemeColorSlot.TertiaryContainer,
        )
        expectedSchemeSlots.forEach { (slot, expectedColorSlot) ->
            assertEquals(
                ColorSpec.Scheme(expectedColorSlot),
                (pack[slot].fill as FillSpec.Solid).color,
                "Tonal 槽位 $slot 色槽不匹配",
            )
        }

        val allowedContainerSlots = setOf(
            SchemeColorSlot.SurfaceContainerLow,
            SchemeColorSlot.SurfaceContainerHigh,
            SchemeColorSlot.SurfaceContainerLowest,
        )
        listOf(
            SurfaceSlot.Summary,
            SurfaceSlot.Details,
            SurfaceSlot.ImageBlock,
            SurfaceSlot.FoldedBox,
            SurfaceSlot.FoldedBoxDialog,
            SurfaceSlot.Pill,
            SurfaceSlot.ControlRaised,
        ).forEach { slot ->
            val color = (pack[slot].fill as FillSpec.Solid).color as ColorSpec.Scheme
            assertTrue(color.slot in allowedContainerSlots, "Tonal 槽位 $slot 必须使用纯净色调容器色")
        }

        assertEquals(
            ColorSpec.Extend(ExtendColorSlot.Green1),
            (pack[SurfaceSlot.SnackbarSuccess].fill as FillSpec.Solid).color,
        )
        assertEquals(
            ColorSpec.Extend(ExtendColorSlot.Red1),
            (pack[SurfaceSlot.SnackbarError].fill as FillSpec.Solid).color,
        )
    }

    @Test
    fun `deriveLiquidGlassColors 深浅模式外阴影透明度分层且浅色保留出厂值`() {
        val sample = Color(0xFF202024)
        val light = deriveLiquidGlassColors(sample, isDark = false)
        assertEquals(Color(0x14000000L), light.shadowIslandPrimary)
        assertEquals(Color(0x0D000000L), light.shadowIslandSecondary)
        assertEquals(Color(0x0A000000L), light.shadowCard)

        val dark = deriveLiquidGlassColors(sample, isDark = true)
        assertEquals(Color(0x85000000L), dark.shadowIslandPrimary)
        assertEquals(Color(0x57000000L), dark.shadowIslandSecondary)
        assertEquals(Color(0x47000000L), dark.shadowCard)
        assertTrue(dark.shadowIslandPrimary.alpha >= 0.50f)
        assertTrue(dark.shadowIslandSecondary.alpha >= 0.30f)
        assertTrue(dark.shadowCard.alpha >= 0.25f)
    }
}
