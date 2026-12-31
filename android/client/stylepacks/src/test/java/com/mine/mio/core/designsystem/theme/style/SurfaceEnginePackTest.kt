package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassColorKeys
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPackId
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.deriveLiquidGlassColors
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePackId
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPackId
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPackId
import com.mine.mio.core.designsystem.theme.style.packs.original.OriginalPageChromeRenderer
import com.mine.mio.core.model.StyleTuningValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 开放式 StylePack 引擎合成契约（4 套内置包 + 动态注册自定义包共用唯一 StyleResolver 管线）。
class SurfaceEnginePackTest {

    @BeforeEach
    fun setUp() = initStylePacksBootstrap()

    @AfterEach
    fun tearDown() = StyleSystemBootstrap.resetForTest()

    private fun resolveEngine(
        pack: StylePack,
        tuning: Map<String, StyleTuningValue> = emptyMap(),
        isDark: Boolean = false,
        allowGlass: Boolean = true,
    ): SurfaceEngine {
        val resolved = StyleResolver.resolve(
            pack = pack,
            rawTuning = tuning,
            baseInput = buildPresetBaseColorInput(presetIndex = 0, isDark = isDark),
            allowGlass = allowGlass,
        )
        return SurfaceEngine(resolved)
    }

    @Test
    fun `Mio原风单基调毛玻璃按采样源与微调参数编译全21槽`() {
        val engine = resolveEngine(MioOriginalPack)
        assertTrue(engine.isGlass)
        assertEquals(16f, engine.staticBackdropBlurDp)

        val composerGlass = engine.specForTest(SurfaceSlot.Composer, hasGlassBackdrop = true)
        val glassEffect = composerGlass.effects.single() as EffectSpec.Glass
        assertEquals(12f, glassEffect.blurDp)
        assertEquals(0.60f, glassEffect.tintAlpha)

        val composerFallback = engine.specForTest(SurfaceSlot.Composer, hasGlassBackdrop = false)
        assertTrue(composerFallback.effects.none { it is EffectSpec.Glass })
        assertTrue(composerFallback.effects.single() is EffectSpec.Grain)

        assertEquals(6f, engine.specForTest(SurfaceSlot.BottomBar, hasGlassBackdrop = false).elevationDp)
        assertEquals(3f, engine.specForTest(SurfaceSlot.SnackbarSuccess, hasGlassBackdrop = false).elevationDp)
    }

    @Test
    fun `allowGlass为false时自动降级为非模糊实底`() {
        val engine = resolveEngine(MioOriginalPack, allowGlass = false)
        assertFalse(engine.isGlass)
        val spec = engine.specForTest(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
        assertEquals(0f, spec.elevationDp)
        assertTrue(spec.effects.none { it is EffectSpec.Glass }, "allowGlass=false 严禁产出 Glass 模糊效果")
        assertTrue(spec.fill is FillSpec.Solid)
    }

    @Test
    fun `StylePackRegistry 四套内置包顺序、渲染器与旧ID回落均对齐契约`() {
        assertEquals(4, StylePackRegistry.builtIn.size)
        assertSame(OriginalPageChromeRenderer, StylePackRegistry.resolve(MioOriginalPackId).chromeRenderer)
        assertSame(NeumorphismPageChromeRenderer, StylePackRegistry.resolve(NeumorphismPackId).chromeRenderer)
        assertSame(LiquidGlassPageChromeRenderer, StylePackRegistry.resolve(LiquidGlassPackId).chromeRenderer)
        assertSame(M3ePageChromeRenderer, StylePackRegistry.resolve(M3ePackId).chromeRenderer)
        for (pack in StylePackRegistry.builtIn) {
            val engine = resolveEngine(pack)
            assertEquals(
                SurfaceSlot.entries.toSet(),
                engine.resolved.compiledSurface.glassAllowedSlots.slots.keys,
                "风格包 ${pack.id} 必须覆盖全 21 槽",
            )
            assertEquals(
                SurfaceSlot.entries.toSet(),
                engine.resolved.compiledSurface.opaqueFallbackSlots.slots.keys,
                "风格包 ${pack.id} 降级表必须覆盖全 21 槽",
            )
        }
        assertEquals(MioOriginalPackId, StylePackRegistry.resolve("mio_classic").id)
        assertEquals(MioOriginalPackId, StylePackRegistry.resolve("unknown_id").id)
    }

    @Test
    fun `纯新拟态与液态玻璃通过各自自持编译器映射外阴影内阴影与方向微边`() {
        val neuEngine = resolveEngine(NeumorphismPack)
        assertFalse(neuEngine.supportsWallpaper)
        assertFalse(neuEngine.isGlass)
        val neuBubble = neuEngine.specForTest(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
        assertTrue(neuBubble.effects.none { it is EffectSpec.Glass })
        assertEquals(2, neuBubble.outerShadows.size)
        assertTrue(neuBubble.innerShadows.isEmpty())
        assertTrue(neuBubble.rimStroke is RimStrokeSpec.DirectionalBevel)

        val neuCode = neuEngine.specForTest(SurfaceSlot.CodeBlock, hasGlassBackdrop = true)
        assertTrue(neuCode.outerShadows.isEmpty())
        assertEquals(2, neuCode.innerShadows.size)
        assertTrue(neuCode.rimStroke is RimStrokeSpec.DirectionalBevel)

        val lgEngine = resolveEngine(LiquidGlassPack)
        assertTrue(lgEngine.isGlass)
        assertTrue(lgEngine.usesChromaticNavLens)
        val lgPill = lgEngine.specForTest(SurfaceSlot.Pill, hasGlassBackdrop = true)
        assertTrue(lgPill.effects.any { it is EffectSpec.Glass })
        assertEquals(2, lgPill.outerShadows.size)
        assertEquals(
            listOf(
                ColorSpec.Named(LiquidGlassColorKeys.SHADOW_ISLAND_PRIMARY),
                ColorSpec.Named(LiquidGlassColorKeys.SHADOW_ISLAND_SECONDARY),
            ),
            lgPill.outerShadows.map { it.color },
        )
        assertEquals(2, lgPill.innerShadows.size)

        val lgBubble = lgEngine.specForTest(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
        assertTrue(lgBubble.effects.none { it is EffectSpec.Glass })
        assertEquals(1, lgBubble.outerShadows.size)
        assertEquals(ColorSpec.Named(LiquidGlassColorKeys.SHADOW_CARD), lgBubble.outerShadows.single().color)
        assertTrue(lgBubble.innerShadows.isEmpty())
    }

    @Test
    fun `声明式微调参数经StyleResolver直接驱动光学通道`() {
        val engine = resolveEngine(
            pack = MioOriginalPack,
            tuning = mapOf(
                "surface_opacity" to StyleTuningValue.FloatVal(0.75f),
                "surface_blur" to StyleTuningValue.FloatVal(24f),
                "border_strength" to StyleTuningValue.FloatVal(0.5f),
            ),
        )
        assertTrue(engine.isGlass)
        assertEquals(24f, engine.staticBackdropBlurDp)
        val bubble = engine.specForTest(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
        val glass = bubble.effects.single() as EffectSpec.Glass
        assertEquals(24f, glass.blurDp)
        assertEquals(0.75f, glass.tintAlpha)
        assertEquals(0.5f, bubble.stroke?.alpha)

        val composer = engine.specForTest(SurfaceSlot.Composer, hasGlassBackdrop = true)
        assertEquals(18f, (composer.effects.single() as EffectSpec.Glass).blurDp)

        val bar = engine.specForTest(SurfaceSlot.BottomBar, hasGlassBackdrop = true)
        assertTrue(bar.effects.none { it is EffectSpec.Glass })
        assertEquals(6f, bar.elevationDp)
    }

    @Test
    fun `userBubbleUsesPrimaryFill 与选区色派生按材质底色自动防同色隐身`() {
        val lg = resolveEngine(LiquidGlassPack)
        val neu = resolveEngine(NeumorphismPack)
        val orig = resolveEngine(MioOriginalPack)

        assertTrue(lg.userBubbleUsesPrimaryFill)
        assertFalse(neu.userBubbleUsesPrimaryFill)
        assertFalse(orig.userBubbleUsesPrimaryFill)

        for (preset in PresetThemes) {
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
    fun `动态注册 StylePack 生效且玻璃导航轨能力引脚对齐`() {
        assertTrue(MioOriginalPack.shapes.shapeFor(16.dp, 6.dp, 16.dp, 16.dp) is RoundedCornerShape)
        assertTrue(LiquidGlassPack.shapes.shapeFor(16.dp, 6.dp, 16.dp, 16.dp) is ContinuousRoundedCornerShape)
        assertTrue(LiquidGlassPack.tokens.shapes.toMaterialShapes().medium is RoundedCornerShape)

        val importedPack = LiquidGlassPack.copy(
            id = "user_imported_crystal_v1",
            label = "用户导入水晶",
        )
        try {
            StylePackRegistry.register(importedPack)
            assertEquals("user_imported_crystal_v1", StylePackRegistry.resolve("user_imported_crystal_v1").id)

            val originalNoGlass = resolveEngine(MioOriginalPack, allowGlass = false)
            assertFalse(originalNoGlass.navUsesGlass)
            assertFalse(originalNoGlass.navUsesChromaticLens)

            val floatingGlass = resolveEngine(MioOriginalPack, allowGlass = true)
            assertFalse(floatingGlass.navUsesGlass)
            assertFalse(floatingGlass.navUsesChromaticLens)

            val liquidCrystal = resolveEngine(LiquidGlassPack, allowGlass = true)
            assertTrue(liquidCrystal.navUsesGlass)
            assertTrue(liquidCrystal.navUsesChromaticLens)
        } finally {
            StylePackRegistry.unregister(importedPack.id)
        }
    }

    @Test
    fun `M3E 色调材质覆盖全 21 槽且零模糊零颗粒零混色`() {
        val expectedByMode = mapOf(
            false to mapOf(
                SurfaceSlot.Card to SchemeColorSlot.SurfaceContainerLowest,
                SurfaceSlot.CardSelected to SchemeColorSlot.SecondaryContainer,
                SurfaceSlot.AssistantBubble to SchemeColorSlot.SurfaceContainerLowest,
                SurfaceSlot.UserBubble to SchemeColorSlot.PrimaryContainer,
                SurfaceSlot.Composer to SchemeColorSlot.SurfaceContainerLowest,
                SurfaceSlot.BottomBar to SchemeColorSlot.SurfaceContainerHigh,
                SurfaceSlot.DialogSurface to SchemeColorSlot.SurfaceContainerHigh,
                SurfaceSlot.Thinking to SchemeColorSlot.SurfaceContainer,
                SurfaceSlot.Summary to SchemeColorSlot.SurfaceContainer,
                SurfaceSlot.CodeBlock to SchemeColorSlot.SurfaceContainer,
                SurfaceSlot.Details to SchemeColorSlot.SurfaceContainer,
                SurfaceSlot.ImageBlock to SchemeColorSlot.SurfaceContainer,
                SurfaceSlot.FoldedBox to SchemeColorSlot.SurfaceContainerHigh,
                SurfaceSlot.FoldedBoxDialog to SchemeColorSlot.SurfaceContainerHigh,
                SurfaceSlot.Pill to SchemeColorSlot.SurfaceContainerHigh,
                SurfaceSlot.ControlRaised to SchemeColorSlot.SurfaceContainerLowest,
                SurfaceSlot.ControlInset to SchemeColorSlot.SurfaceContainer,
                SurfaceSlot.DialogInset to SchemeColorSlot.SurfaceContainer,
                SurfaceSlot.Badge to SchemeColorSlot.TertiaryContainer,
            ),
            true to mapOf(
                SurfaceSlot.Card to SchemeColorSlot.SurfaceContainer,
                SurfaceSlot.CardSelected to SchemeColorSlot.SecondaryContainer,
                SurfaceSlot.AssistantBubble to SchemeColorSlot.SurfaceContainerHigh,
                SurfaceSlot.UserBubble to SchemeColorSlot.PrimaryContainer,
                SurfaceSlot.Composer to SchemeColorSlot.SurfaceContainerHighest,
                SurfaceSlot.BottomBar to SchemeColorSlot.SurfaceContainerHighest,
                SurfaceSlot.DialogSurface to SchemeColorSlot.SurfaceContainerHighest,
                SurfaceSlot.Thinking to SchemeColorSlot.SurfaceContainer,
                SurfaceSlot.Summary to SchemeColorSlot.SurfaceContainerLow,
                SurfaceSlot.CodeBlock to SchemeColorSlot.SurfaceContainer,
                SurfaceSlot.Details to SchemeColorSlot.SurfaceContainerLow,
                SurfaceSlot.ImageBlock to SchemeColorSlot.SurfaceContainerLow,
                SurfaceSlot.FoldedBox to SchemeColorSlot.SurfaceContainerHigh,
                SurfaceSlot.FoldedBoxDialog to SchemeColorSlot.SurfaceContainerHigh,
                SurfaceSlot.Pill to SchemeColorSlot.SurfaceContainerHigh,
                SurfaceSlot.ControlRaised to SchemeColorSlot.SurfaceContainerHigh,
                SurfaceSlot.ControlInset to SchemeColorSlot.SurfaceContainerLowest,
                SurfaceSlot.DialogInset to SchemeColorSlot.SurfaceContainerLow,
                SurfaceSlot.Badge to SchemeColorSlot.TertiaryContainer,
            ),
        )

        expectedByMode.forEach { (isDark, expectedSchemeSlots) ->
            val engine = resolveEngine(M3ePack, isDark = isDark)
            val pack = engine.resolved.compiledSurface.glassAllowedSlots
            assertEquals(SurfaceSlot.entries.toSet(), pack.slots.keys)

            SurfaceSlot.entries.forEach { slot ->
                val spec = pack[slot]
                assertTrue(spec.effects.none { it is EffectSpec.Glass }, "M3E (isDark=$isDark) 槽位 $slot 严禁包含 Glass")
                assertTrue(spec.effects.none { it is EffectSpec.Grain }, "M3E (isDark=$isDark) 槽位 $slot 严禁包含 Grain")
                val fill = spec.fill as FillSpec.Solid
                assertFalse(fill.color is ColorSpec.Blend, "M3E (isDark=$isDark) 槽位 $slot 严禁使用 ColorSpec.Blend")
                assertEquals(1f, fill.alpha, "M3E (isDark=$isDark) 槽位 $slot 必须保持满不透明")
                assertNull(spec.stroke, "M3E (isDark=$isDark) 槽位 $slot 严禁发丝描边")
            }

            expectedSchemeSlots.forEach { (slot, expectedColorSlot) ->
                assertEquals(
                    ColorSpec.Scheme(expectedColorSlot),
                    (pack[slot].fill as FillSpec.Solid).color,
                    "M3E (isDark=$isDark) 槽位 $slot 色槽不匹配",
                )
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

    @Test
    fun `Mio原风暗色表面明度阶梯满足ControlInset低于Canvas低于Card低于DialogSurface`() {
        fun resolveSchemeColor(spec: ColorSpec, scheme: androidx.compose.material3.ColorScheme): Color {
            val slot = (spec as ColorSpec.Scheme).slot
            return when (slot) {
                SchemeColorSlot.Surface -> scheme.surface
                SchemeColorSlot.SurfaceContainerLowest -> scheme.surfaceContainerLowest
                SchemeColorSlot.SurfaceContainerLow -> scheme.surfaceContainerLow
                SchemeColorSlot.SurfaceContainer -> scheme.surfaceContainer
                SchemeColorSlot.SurfaceContainerHigh -> scheme.surfaceContainerHigh
                SchemeColorSlot.SurfaceContainerHighest -> scheme.surfaceContainerHighest
                SchemeColorSlot.SurfaceBright -> scheme.surfaceBright
                else -> error("Unexpected slot in Original dark hierarchy check: $slot")
            }
        }

        for (presetIndex in PresetThemes.indices) {
            val darkInput = buildPresetBaseColorInput(presetIndex = presetIndex, isDark = true)
            val resolved = StyleResolver.resolve(pack = MioOriginalPack, baseInput = darkInput, allowGlass = true)
            val engine = SurfaceEngine(resolved)

            fun solidSlotLuminance(slot: SurfaceSlot): Float {
                val fill = engine.specForTest(slot, hasGlassBackdrop = true).fill as FillSpec.Solid
                return resolveSchemeColor(fill.color, darkInput.scheme).luminance()
            }

            val controlInsetLum = solidSlotLuminance(SurfaceSlot.ControlInset)
            val pageCanvasLum = resolveSchemeColor(engine.resolved.compiledSurface.semantics.pageCanvasColor, darkInput.scheme).luminance()
            val cardLum = solidSlotLuminance(SurfaceSlot.Card)
            val controlRaisedLum = solidSlotLuminance(SurfaceSlot.ControlRaised)
            val dialogLum = solidSlotLuminance(SurfaceSlot.DialogSurface)
            val bottomBarLum = solidSlotLuminance(SurfaceSlot.BottomBar)

            assertEquals(cardLum, controlRaisedLum, 1e-5f, "Preset $presetIndex dark ControlRaised must match Card")
            assertTrue(
                controlInsetLum < pageCanvasLum && pageCanvasLum < cardLum && cardLum < dialogLum,
                "Preset $presetIndex dark luminance ladder broken: inset=$controlInsetLum < canvas=$pageCanvasLum < card=$cardLum < dialog=$dialogLum",
            )
            assertTrue(bottomBarLum > pageCanvasLum, "Preset $presetIndex dark BottomBar must rise above canvas")
        }
    }
}
