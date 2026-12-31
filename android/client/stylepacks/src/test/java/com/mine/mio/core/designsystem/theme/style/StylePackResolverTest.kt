package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.LocalBodyFonts
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.buildPackTypography
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.designsystem.theme.InkFill
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPackId
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StylePackResolverTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    // ---------- T01: 4 built-in packs, registry lifecycle, optical invariants, 31-param Typography ----------

    @Test
    fun t01_registryOrderFallbackAndDynamicLifecycle() {
        assertEquals(
            listOf("mio_floating", "mio_neumorphism", "mio_liquid_glass", "mio_m3e"),
            StylePackRegistry.builtIn.map { it.id },
        )
        assertEquals("mio_floating", StylePackRegistry.resolve("mio_classic").id)
        assertEquals("mio_floating", StylePackRegistry.resolve("unknown_pack_id").id)
        assertEquals("mio_neumorphism", StylePackRegistry.resolve("mio_neumorphism").id)
        assertEquals("mio_liquid_glass", StylePackRegistry.resolve("mio_liquid_glass").id)
        assertEquals("mio_m3e", StylePackRegistry.resolve("mio_m3e").id)

        val debugPack = MioOriginalPack.copy(
            id = "test_debug_touchstone_pack",
            label = "Debug Touchstone",
            isDebugOnly = true,
        )
        try {
            StylePackRegistry.register(debugPack)
            assertEquals("test_debug_touchstone_pack", StylePackRegistry.resolve("test_debug_touchstone_pack").id)
            assertFalse(
                "Debug-only pack must stay hidden from allVisible(includeDebug = false)",
                StylePackRegistry.allVisible(includeDebug = false).any { it.id == debugPack.id },
            )
            assertTrue(
                "Debug-only pack must appear in allVisible(includeDebug = true)",
                StylePackRegistry.allVisible(includeDebug = true).any { it.id == debugPack.id },
            )
            assertTrue(StylePackRegistry.unregister(debugPack.id))
            assertEquals("mio_floating", StylePackRegistry.resolve(debugPack.id).id)
        } finally {
            StylePackRegistry.unregister(debugPack.id)
        }
    }

    @Test
    fun t01_fourBuiltInPacksPreserveLightAndDarkOpticalInvariants() {
        for (presetIndex in PresetThemes.indices) {
            for (isDark in listOf(false, true)) {
                val baseInput = buildPresetBaseColorInput(presetIndex, isDark)

                // 1) MioOriginalPack: sole glass paradigm + 3 tunings + allowGlass fallback
                val origResolved = StyleResolver.resolve(
                    pack = MioOriginalPack,
                    rawTuning = mapOf(
                        "surface_opacity" to StyleTuningValue.FloatVal(0.75f),
                        "surface_blur" to StyleTuningValue.FloatVal(24f),
                        "border_strength" to StyleTuningValue.FloatVal(0.5f),
                    ),
                    baseInput = baseInput,
                    allowGlass = true,
                )
                val origEngine = SurfaceEngine(origResolved)
                assertTrue("Original pack must support glass", origEngine.isGlass)
                assertEquals(24f, origEngine.staticBackdropBlurDp, 1e-4f)
                val origBubble = origEngine.specForTest(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
                val origGlass = origBubble.effects.filterIsInstance<EffectSpec.Glass>().singleOrNull()
                assertNotNull("Original AssistantBubble must emit EffectSpec.Glass", origGlass)
                assertEquals(24f, origGlass!!.blurDp, 1e-4f)
                assertEquals(0.75f, origGlass.tintAlpha, 1e-4f)
                assertEquals(0.5f, origBubble.stroke?.alpha ?: -1f, 1e-4f)

                val origNoGlass = SurfaceEngine(
                    StyleResolver.resolve(
                        pack = MioOriginalPack,
                        rawTuning = emptyMap(),
                        baseInput = baseInput,
                        allowGlass = false,
                    ),
                )
                assertFalse(origNoGlass.isGlass)
                assertTrue(
                    origNoGlass.specForTest(SurfaceSlot.AssistantBubble, hasGlassBackdrop = true)
                        .effects.none { it is EffectSpec.Glass },
                )

                // 2) LiquidGlassPack: dark OLED #000000, light white sheet, 0 blur on content slots, blur on floating slots
                val lgResolved = StyleResolver.resolve(
                    pack = LiquidGlassPack,
                    rawTuning = mapOf(
                        "glass_opacity" to StyleTuningValue.FloatVal(0.75f),
                        "glass_blur" to StyleTuningValue.FloatVal(26f),
                        "rim_strength" to StyleTuningValue.FloatVal(0.8f),
                    ),
                    baseInput = baseInput,
                    allowGlass = true,
                )
                if (isDark) {
                    assertEquals(Color.Black, lgResolved.colors.colorScheme.background)
                    assertEquals(Color.Black, lgResolved.colors.colorScheme.surface)
                } else {
                    assertEquals(Color.White, lgResolved.colors.colorScheme.surfaceBright)
                }
                val lgEngine = SurfaceEngine(lgResolved)
                assertTrue(lgEngine.isGlass)
                assertTrue(lgEngine.usesChromaticNavLens)
                assertTrue(lgEngine.navUsesGlass)
                assertTrue(lgEngine.navUsesChromaticLens)
                assertTrue(lgEngine.userBubbleUsesPrimaryFill)
                assertEquals(26f, lgEngine.staticBackdropBlurDp, 1e-4f)
                for (contentSlot in listOf(
                    SurfaceSlot.AssistantBubble,
                    SurfaceSlot.UserBubble,
                    SurfaceSlot.Card,
                    SurfaceSlot.CodeBlock,
                    SurfaceSlot.Thinking,
                )) {
                    assertTrue(
                        "LiquidGlass content slot $contentSlot must have zero glass blur",
                        lgEngine.specForTest(contentSlot, hasGlassBackdrop = true).effects.none { it is EffectSpec.Glass },
                    )
                }
                for (floatingSlot in listOf(SurfaceSlot.Composer, SurfaceSlot.BottomBar, SurfaceSlot.Pill)) {
                    val glass = lgEngine.specForTest(floatingSlot, hasGlassBackdrop = true)
                        .effects.filterIsInstance<EffectSpec.Glass>().singleOrNull()
                    assertNotNull("LiquidGlass floating slot $floatingSlot must emit glass blur", glass)
                    assertEquals(0.75f, glass!!.tintAlpha, 1e-4f)
                }

                // 3) NeumorphismPack: Monolith luma clamp + suspendWallpaper + bevel_strength
                val neuResolved = StyleResolver.resolve(
                    pack = NeumorphismPack,
                    rawTuning = mapOf("bevel_strength" to StyleTuningValue.FloatVal(0f)),
                    baseInput = baseInput,
                    allowGlass = true,
                )
                val neuBg = neuResolved.colors.colorScheme.background
                val neuLuma = perceptualLuma(neuBg)
                if (isDark) {
                    assertNotEquals(Color.Black, neuBg)
                    assertTrue("Dark monolith luma out of bounds: $neuLuma", neuLuma in 0.15f..0.225f)
                } else {
                    assertNotEquals(Color.White, neuBg)
                    assertTrue("Light monolith luma out of bounds: $neuLuma", neuLuma in 0.875f..0.93f)
                }
                assertFalse(packSupportsCapability(NeumorphismPack, StyleCapability.Wallpaper))
                val neuEngine = SurfaceEngine(neuResolved)
                assertFalse(neuEngine.supportsWallpaper)
                assertFalse(neuEngine.isGlass)
                val neuCardZeroBevel = neuEngine.specForTest(SurfaceSlot.Card, hasGlassBackdrop = true)
                assertEquals(2, neuCardZeroBevel.outerShadows.size)
                assertNull("bevel_strength=0 must remove DirectionalBevel", neuCardZeroBevel.rimStroke)

                val neuDefaultEngine = SurfaceEngine(
                    StyleResolver.resolve(
                        pack = NeumorphismPack,
                        rawTuning = emptyMap(),
                        baseInput = baseInput,
                        allowGlass = true,
                    ),
                )
                assertTrue(
                    neuDefaultEngine.specForTest(SurfaceSlot.Card, hasGlassBackdrop = true)
                        .rimStroke is RimStrokeSpec.DirectionalBevel,
                )

                // 4) M3ePack: autonomous boolean toggles + pure tonal 21 slots
                assertEquals(
                    listOf(
                        StyleSettingKeys.SHOW_MESSAGE_BUBBLE,
                        StyleSettingKeys.AVATAR_SURGE,
                        StyleSettingKeys.MESSAGE_ANIMATION,
                        StyleSettingKeys.SCROLL_BOUNCE,
                    ),
                    M3ePack.tuningSchema.map { it.key },
                )
                assertEquals(78.dp, M3ePack.tokens.baselines.bottomNavClearance)
                assertEquals(74.dp, MioOriginalPack.tokens.baselines.bottomNavClearance)
                val m3eResolved = StyleResolver.resolve(
                    pack = M3ePack,
                    rawTuning = emptyMap(),
                    baseInput = baseInput,
                    allowGlass = true,
                )
                val m3eEngine = SurfaceEngine(m3eResolved)
                assertFalse(m3eEngine.isGlass)
                val expectedM3eCardSlot = if (baseInput.isDark) {
                    SchemeColorSlot.SurfaceContainer
                } else {
                    SchemeColorSlot.SurfaceContainerLowest
                }
                assertEquals(
                    ColorSpec.Scheme(expectedM3eCardSlot),
                    (m3eEngine.specForTest(SurfaceSlot.Card, hasGlassBackdrop = true).fill as? FillSpec.Solid)?.color,
                )
                assertEquals(
                    ColorSpec.Scheme(SchemeColorSlot.TertiaryContainer),
                    (m3eEngine.specForTest(SurfaceSlot.Badge, hasGlassBackdrop = true).fill as? FillSpec.Solid)?.color,
                )
                for (slot in SurfaceSlot.entries) {
                    val spec = m3eEngine.specForTest(slot, hasGlassBackdrop = true)
                    assertTrue("M3E $slot must have zero glass", spec.effects.none { it is EffectSpec.Glass })
                    assertTrue("M3E $slot must have zero grain", spec.effects.none { it is EffectSpec.Grain })
                    assertNull("M3E $slot must have zero stroke", spec.stroke)
                }
            }
        }
    }

    @Test
    fun t01_buildPackTypographyUses31ParamConstructorAndPreservesEmphasizedSlots() {
        val standardSerif = buildPackTypography(
            MioOriginalPack.tokens.typography.copy(fontFamily = FontFamily.Serif, useExpressiveTypography = false),
        )
        assertEquals(FontFamily.Serif, standardSerif.bodyLarge.fontFamily)
        assertEquals(FontFamily.Serif, standardSerif.headlineLarge.fontFamily)
        assertEquals(FontFamily.Serif, standardSerif.headlineLargeEmphasized.fontFamily)
        assertEquals(FontFamily.Serif, standardSerif.titleLargeEmphasized.fontFamily)
        assertEquals(FontFamily.Serif, standardSerif.bodyLargeEmphasized.fontFamily)
        assertEquals(FontFamily.Serif, standardSerif.labelLargeEmphasized.fontFamily)
        assertNotEquals(
            "31-param Typography must keep emphasized headline distinct from regular headline",
            standardSerif.headlineLarge,
            standardSerif.headlineLargeEmphasized,
        )

        val expressiveSerif = buildPackTypography(
            MioOriginalPack.tokens.typography.copy(fontFamily = FontFamily.Serif, useExpressiveTypography = true),
        )
        assertEquals(standardSerif.headlineLargeEmphasized, expressiveSerif.headlineLarge)
        assertEquals(FontFamily.Serif, expressiveSerif.headlineLarge.fontFamily)
    }

    @Test
    fun t01_customModifierHookExecutesInModifierSurfaceAndShapeSliceZeroesOpenEdges() {
        val baseShapes = MioOriginalPack.tokens.shapes
        val tokens = StyleShapeTokens.fromGeometry(
            xsCorner = baseShapes.xsCorner,
            smallCorner = baseShapes.smallCorner,
            mediumCorner = baseShapes.mediumCorner,
            largeCorner = baseShapes.largeCorner,
            groupOuterCorner = baseShapes.groupOuterCorner,
            groupInnerCorner = baseShapes.groupInnerCorner,
            groupItemSpacing = baseShapes.groupItemSpacing,
            bubbleTailCorner = baseShapes.bubbleTailCorner,
            cornerCurve = baseShapes.cornerCurve,
            bubble = RoundedCornerShape(16.dp),
        )
        val slicedTop = tokens.bubbleSlice(openTop = true, openBottom = false) as RoundedCornerShape
        val slicedBottom = tokens.bubbleSlice(openTop = false, openBottom = true) as RoundedCornerShape
        assertNotEquals(slicedTop, slicedBottom)
        assertEquals(tokens.materialMedium, tokens.toMaterialShapes().medium)

        val spec = SurfaceSpec(
            fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
            customModifier = { _ -> this.testTag("custom_modifier_hook_applied") },
        )
        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(),
                effectSettings = EffectSettings(),
                isDark = false,
            ) {
                val style = resolveSurfaceStyle(spec)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .surface(style, RoundedCornerShape(8.dp)),
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("custom_modifier_hook_applied").assertExists()
    }

    // ---------- T03: ProvideMioStyleHost single-source dual-root injection ----------

    @Test
    fun t03_provideMioStyleHostProducesIdenticalLocalsAcrossIndependentRoots() {
        val themeSettings = ThemeSettings(
            colorMode = ColorMode.Dark,
            themeId = PresetThemes[1].id,
        )
        val effectSettings = EffectSettings(
            styleKitId = LiquidGlassPackId,
            tuningByStyleKit = mapOf(
                LiquidGlassPackId to mapOf(
                    "glass_blur" to StyleTuningValue.FloatVal(28f),
                    "glass_opacity" to StyleTuningValue.FloatVal(0.80f),
                    StyleSettingKeys.SCROLL_BOUNCE to StyleTuningValue.BoolVal(true),
                    StyleSettingKeys.AVATAR_SURGE to StyleTuningValue.BoolVal(true),
                    StyleSettingKeys.MESSAGE_ANIMATION to StyleTuningValue.BoolVal(true),
                ),
            ),
        )
        val fontSettings = FontSettings(fontSize = 22, fontWeight = 600)

        data class CapturedHostState(
            val packId: String,
            val blurDp: Float,
            val canvasBg: Color,
            val bodySizeSp: Int?,
            val bodyWeight: Int?,
            val scrollBounce: Boolean,
        )

        var rootA: CapturedHostState? = null
        var rootB: CapturedHostState? = null

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = themeSettings,
                effectSettings = effectSettings,
                fontSettings = fontSettings,
                isDark = true,
                allowGlass = true,
            ) {
                rootA = CapturedHostState(
                    packId = LocalMioStyleKit.current.id,
                    blurDp = LocalSurfaceEngine.current.staticBackdropBlurDp,
                    canvasBg = MaterialTheme.colorScheme.background,
                    bodySizeSp = LocalBodyFonts.current.fontSizeSp,
                    bodyWeight = LocalBodyFonts.current.fontWeightValue,
                    scrollBounce = LocalSurfaceEngine.current.boolSetting(StyleSettingKeys.SCROLL_BOUNCE),
                )
            }
            ProvideMioStyleHost(
                themeSettings = themeSettings,
                effectSettings = effectSettings,
                fontSettings = fontSettings,
                isDark = true,
                allowGlass = true,
            ) {
                rootB = CapturedHostState(
                    packId = LocalMioStyleKit.current.id,
                    blurDp = LocalSurfaceEngine.current.staticBackdropBlurDp,
                    canvasBg = MaterialTheme.colorScheme.background,
                    bodySizeSp = LocalBodyFonts.current.fontSizeSp,
                    bodyWeight = LocalBodyFonts.current.fontWeightValue,
                    scrollBounce = LocalSurfaceEngine.current.boolSetting(StyleSettingKeys.SCROLL_BOUNCE),
                )
            }
        }
        compose.waitForIdle()

        val resolvedRootA = requireNotNull(rootA)
        assertEquals(resolvedRootA, rootB)
        assertEquals(LiquidGlassPackId, resolvedRootA.packId)
        assertEquals(28f, resolvedRootA.blurDp, 1e-4f)
        assertEquals(Color.Black, resolvedRootA.canvasBg)
        assertEquals(22, resolvedRootA.bodySizeSp)
        assertEquals(600, resolvedRootA.bodyWeight)
        assertTrue(resolvedRootA.scrollBounce)
    }

    // ---------- T05: StyleTuningSchema validation & authoritative sanitize ----------

    @Test
    fun t05_schemaInvariantsAndSanitizeRejectUndeclaredNaNAndOutOfBounds() {
        assertThrows(IllegalArgumentException::class.java) {
            StyleTuningParam.FloatRange("bad_range", "Bad", min = 1f, max = 1f, step = 0.1f, defaultValue = 1f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            StyleTuningParam.FloatRange("bad_step", "Bad", min = 0f, max = 1f, step = 0f, defaultValue = 0.5f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            StyleTuningParam.FloatRange("bad_def", "Bad", min = 0f, max = 1f, step = 0.1f, defaultValue = 1.5f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            StyleTuningParam.EnumChoice("empty_enum", "Bad", options = emptyMap(), defaultValue = "a")
        }
        assertThrows(IllegalArgumentException::class.java) {
            StyleTuningParam.EnumChoice("bad_enum_def", "Bad", options = mapOf("a" to "A"), defaultValue = "z")
        }

        val schema = StyleTuningSchema(
            listOf(
                StyleTuningParam.FloatRange("opacity", "透明度", min = 0.45f, max = 1.0f, step = 0.05f, defaultValue = 0.60f),
                StyleTuningParam.BooleanToggle("grid", "网格", defaultValue = false),
                StyleTuningParam.EnumChoice("finish", "质感", options = mapOf("matte" to "哑光", "gloss" to "高光"), defaultValue = "matte"),
            ),
        )
        val dirty = mapOf(
            "baseKind" to StyleTuningValue.TextVal("solid"),
            "grainOpacity" to StyleTuningValue.FloatVal(0.9f),
            "opacity" to StyleTuningValue.FloatVal(Float.NaN),
            "grid" to StyleTuningValue.FloatVal(1f),
            "finish" to StyleTuningValue.TextVal("invalid_option"),
        )
        val cleaned = schema.sanitize(dirty)
        assertEquals(setOf("opacity", "grid", "finish"), cleaned.keys)
        assertFalse("Undeclared baseKind must be stripped", cleaned.containsKey("baseKind"))
        assertEquals(0.60f, (cleaned["opacity"] as StyleTuningValue.FloatVal).value, 1e-4f)
        assertEquals(false, (cleaned["grid"] as StyleTuningValue.BoolVal).value)
        assertEquals("matte", (cleaned["finish"] as StyleTuningValue.TextVal).value)
        assertFalse(schema.isCustomized(dirty))

        // Out-of-bounds clamping & step snapping
        val clamped = schema.sanitize(
            mapOf(
                "opacity" to StyleTuningValue.FloatVal(0.73f),
                "grid" to StyleTuningValue.BoolVal(true),
                "finish" to StyleTuningValue.TextVal("gloss"),
            ),
        )
        assertEquals(0.75f, (clamped["opacity"] as StyleTuningValue.FloatVal).value, 1e-4f)
        assertTrue(schema.isCustomized(clamped))

        val highOverflow = schema.sanitize(mapOf("opacity" to StyleTuningValue.FloatVal(999f)))
        assertEquals(1.0f, (highOverflow["opacity"] as StyleTuningValue.FloatVal).value, 1e-4f)
        val infReset = schema.sanitize(mapOf("opacity" to StyleTuningValue.FloatVal(Float.POSITIVE_INFINITY)))
        assertEquals(0.60f, (infReset["opacity"] as StyleTuningValue.FloatVal).value, 1e-4f)

        // Built-in 4 packs exact declared tuning keys (material + autonomous OS toggles)
        val commonAutonomousKeys = listOf(
            StyleSettingKeys.SHOW_MESSAGE_BUBBLE,
            StyleSettingKeys.AVATAR_SURGE,
            StyleSettingKeys.MESSAGE_ANIMATION,
            StyleSettingKeys.SCROLL_BOUNCE,
        )
        assertEquals(
            listOf("surface_opacity", "surface_blur", "border_strength") + commonAutonomousKeys,
            MioOriginalPack.tuningSchema.map { it.key },
        )
        assertEquals(
            listOf("glass_opacity", "glass_blur", "rim_strength") + commonAutonomousKeys,
            LiquidGlassPack.tuningSchema.map { it.key },
        )
        assertEquals(
            listOf("bevel_strength") + commonAutonomousKeys,
            NeumorphismPack.tuningSchema.map { it.key },
        )
        assertEquals(commonAutonomousKeys, M3ePack.tuningSchema.map { it.key })
    }

    // ---------- T08: 1 pack = 1 font + fontSize/fontWeight wired into LocalBodyFonts ----------

    @Test
    fun t08_onePackOneFontIgnoresLegacyFontGroupIdAndPropagatesSizeAndWeight() {
        val serifPack = MioOriginalPack.copy(
            id = "test_serif_font_pack",
            label = "Serif Test Pack",
            tokens = MioOriginalPack.tokens.copy(
                typography = MioOriginalPack.tokens.typography.copy(
                    fontFamily = FontFamily.Serif,
                    useExpressiveTypography = false,
                ),
            ),
        )
        try {
            StylePackRegistry.register(serifPack)
            var capturedBodyFonts: CustomTextFonts? = null
            var capturedUiFontFamily: FontFamily? = null

            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(),
                    effectSettings = EffectSettings(styleKitId = serifPack.id),
                    fontSettings = FontSettings(
                        fontGroupId = "monospace",
                        fontSize = 24,
                        fontWeight = 700,
                    ),
                    isDark = false,
                ) {
                    capturedBodyFonts = LocalBodyFonts.current
                    capturedUiFontFamily = MaterialTheme.typography.bodyLarge.fontFamily
                }
            }
            compose.waitForIdle()

            assertEquals(FontFamily.Serif, capturedUiFontFamily)
            val resolvedBodyFonts = requireNotNull(capturedBodyFonts)
            assertEquals(FontFamily.Serif, resolvedBodyFonts.fontFamily)
            assertEquals(24, resolvedBodyFonts.fontSizeSp)
            assertEquals(700, resolvedBodyFonts.fontWeightValue)

            val appliedBodyLarge = resolvedBodyFonts.applyToStyle(TextStyle(fontSize = 16.sp, lineHeight = 24.sp))
            assertEquals(FontFamily.Serif, appliedBodyLarge.fontFamily)
            assertEquals(24.sp, appliedBodyLarge.fontSize)
            assertEquals(FontWeight(700), appliedBodyLarge.fontWeight)
            assertEquals(36.sp, appliedBodyLarge.lineHeight)

            // Small body text (e.g. ReasoningContent 12.sp) scales proportionally rather than inflating to 16.sp/24.sp
            val appliedBodySmall = resolvedBodyFonts.applyToStyle(TextStyle(fontSize = 12.sp, lineHeight = 16.sp))
            assertEquals(FontFamily.Serif, appliedBodySmall.fontFamily)
            assertEquals(18.sp, appliedBodySmall.fontSize)
            assertEquals(FontWeight(700), appliedBodySmall.fontWeight)
            assertEquals(24.sp, appliedBodySmall.lineHeight)

            val defaultBodyFonts = CustomTextFonts.forStylePack(FontFamily.Serif, fontSizeSp = 16, fontWeight = 400)
            val preservedSmall = defaultBodyFonts.applyToStyle(TextStyle(fontSize = 12.sp, lineHeight = 16.sp))
            assertEquals(12.sp, preservedSmall.fontSize)
            assertEquals(16.sp, preservedSmall.lineHeight)

            val appliedUnspecified = resolvedBodyFonts.applyToStyle(TextStyle.Default)
            assertEquals(24.sp, appliedUnspecified.fontSize)
            assertEquals(36.sp, appliedUnspecified.lineHeight)

            // Out-of-bounds clamping
            val clampedLow = CustomTextFonts.forStylePack(FontFamily.Serif, fontSizeSp = 4, fontWeight = 20)
            assertEquals(FontSettings.MIN_FONT_SIZE, clampedLow.fontSizeSp)
            assertEquals(100, clampedLow.fontWeightValue)
            val clampedHigh = CustomTextFonts.forStylePack(FontFamily.Serif, fontSizeSp = 88, fontWeight = 1200)
            assertEquals(FontSettings.MAX_FONT_SIZE, clampedHigh.fontSizeSp)
            assertEquals(900, clampedHigh.fontWeightValue)
        } finally {
            StylePackRegistry.unregister(serifPack.id)
        }
    }

    // ---------- T09: OS autonomous capabilities & settingsSchema + zero colorTransitionMs ----------

    @Test
    fun t09_autonomousCapabilitiesAndSettingsArePackScopedAndFailClosedForUndeclaredKeys() {
        assertTrue(packSupportsCapability(MioOriginalPack, StyleCapability.Wallpaper))
        assertTrue(packSupportsCapability(LiquidGlassPack, StyleCapability.Wallpaper))
        assertTrue(packSupportsCapability(M3ePack, StyleCapability.Wallpaper))
        assertFalse(packSupportsCapability(NeumorphismPack, StyleCapability.Wallpaper))
        for (pack in listOf(MioOriginalPack, LiquidGlassPack, NeumorphismPack, M3ePack)) {
            assertTrue("${pack.id} must declare InkPack capability", packSupportsCapability(pack, StyleCapability.InkPack))
        }

        // Declared defaults on MioOriginalPack
        assertTrue(resolveStyleBoolSetting(MioOriginalPack, emptyMap(), StyleSettingKeys.SHOW_MESSAGE_BUBBLE))
        assertTrue(resolveStyleBoolSetting(MioOriginalPack, emptyMap(), StyleSettingKeys.AVATAR_SURGE))
        assertFalse(resolveStyleBoolSetting(MioOriginalPack, emptyMap(), StyleSettingKeys.MESSAGE_ANIMATION))
        assertFalse(resolveStyleBoolSetting(MioOriginalPack, emptyMap(), StyleSettingKeys.SCROLL_BOUNCE))

        // Overriding declared keys takes effect
        val customTuning = mapOf(
            StyleSettingKeys.SHOW_MESSAGE_BUBBLE to StyleTuningValue.BoolVal(false),
            StyleSettingKeys.SCROLL_BOUNCE to StyleTuningValue.BoolVal(true),
        )
        assertFalse(resolveStyleBoolSetting(MioOriginalPack, customTuning, StyleSettingKeys.SHOW_MESSAGE_BUBBLE))
        assertTrue(resolveStyleBoolSetting(MioOriginalPack, customTuning, StyleSettingKeys.SCROLL_BOUNCE))

        // Undeclared keys fail closed to false even if injected in tuning map
        val strippedPack = MioOriginalPack.copy(
            id = "test_stripped_autonomy",
            capabilities = emptySet(),
            tuningSchema = StyleTuningSchema.Empty,
        )
        assertFalse(packSupportsCapability(strippedPack, StyleCapability.Wallpaper))
        assertFalse(resolveStyleBoolSetting(strippedPack, mapOf(StyleSettingKeys.SHOW_MESSAGE_BUBBLE to StyleTuningValue.BoolVal(true)), StyleSettingKeys.SHOW_MESSAGE_BUBBLE))
        assertFalse(resolveStyleBoolSetting(strippedPack, mapOf(StyleSettingKeys.SCROLL_BOUNCE to StyleTuningValue.BoolVal(true)), StyleSettingKeys.SCROLL_BOUNCE))
    }

    @Test
    fun t09_instantColorTransitionMsZeroSkips360msLerpAndOutputsTargetColorImmediately() {
        val instantPack = MioOriginalPack.copy(
            id = "test_instant_transition_pack",
            label = "Instant Transition Pack",
            tokens = MioOriginalPack.tokens.copy(
                motion = MioOriginalPack.tokens.motion.copy(
                    paradigm = MotionParadigm.Instant,
                    pressFeedback = PressFeedback.None,
                    colorTransitionMs = 0,
                ),
            ),
        )
        val zeroMsSpringPack = MioOriginalPack.copy(
            id = "test_zero_ms_spring_pack",
            label = "Zero Ms Spring Pack",
            tokens = MioOriginalPack.tokens.copy(
                motion = MioOriginalPack.tokens.motion.copy(
                    colorTransitionMs = 0,
                ),
            ),
        )
        try {
            StylePackRegistry.register(instantPack)
            StylePackRegistry.register(zeroMsSpringPack)
            var activeThemeId by mutableStateOf(PresetThemes[0].id)
            var instantScheme: ColorScheme? = null
            var zeroMsScheme: ColorScheme? = null
            var animatedScheme: ColorScheme? = null

            compose.mainClock.autoAdvance = false
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = activeThemeId),
                    effectSettings = EffectSettings(styleKitId = instantPack.id),
                    isDark = false,
                ) {
                    instantScheme = MaterialTheme.colorScheme
                }
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = activeThemeId),
                    effectSettings = EffectSettings(styleKitId = zeroMsSpringPack.id),
                    isDark = false,
                ) {
                    zeroMsScheme = MaterialTheme.colorScheme
                }
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(colorMode = ColorMode.Light, themeId = activeThemeId),
                    effectSettings = EffectSettings(styleKitId = MioBuiltInStylePacks.PRIMARY_PACK_ID),
                    isDark = false,
                ) {
                    animatedScheme = MaterialTheme.colorScheme
                }
            }
            compose.mainClock.advanceTimeByFrame()
            val startPrimary = PresetThemes[0].getColorScheme(false).primary
            val targetPrimary = PresetThemes[1].getColorScheme(false).primary
            assertEquals(startPrimary, instantScheme?.primary)
            assertEquals(startPrimary, zeroMsScheme?.primary)
            assertEquals(startPrimary, animatedScheme?.primary)

            compose.runOnIdle {
                activeThemeId = PresetThemes[1].id
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            assertEquals(
                "MotionParadigm.Instant with colorTransitionMs == 0 must skip 360ms lerp and output target primary immediately",
                targetPrimary,
                instantScheme?.primary,
            )
            assertEquals(
                "colorTransitionMs == 0 must skip 360ms lerp and output target primary immediately",
                targetPrimary,
                zeroMsScheme?.primary,
            )
            assertNotEquals(
                "Control 360ms pack must still be mid-lerp after 32ms",
                targetPrimary,
                animatedScheme?.primary,
            )

            compose.mainClock.advanceTimeBy(400L)
            compose.mainClock.advanceTimeByFrame()
            assertEquals(
                "Control 360ms pack must reach target primary after transition completes",
                targetPrimary,
                animatedScheme?.primary,
            )
        } finally {
            compose.mainClock.autoAdvance = true
            StylePackRegistry.unregister(instantPack.id)
            StylePackRegistry.unregister(zeroMsSpringPack.id)
        }
    }

    @Test
    fun t3_allFourBuiltInPacksOutputComplete148SlotsWithPureFlowAndResolvedInk() {
        for (pack in StylePackRegistry.builtIn) {
            for (isDark in listOf(false, true)) {
                for (inkId in InkPackId.ALL) {
                    val baseInput = buildPresetBaseColorInput(presetIndex = 0, isDark = isDark, inkPackId = inkId)
                    val inputSlotCount = allColorSchemeNamedSlots(baseInput.scheme).size +
                        allAppTextNamedSlots(baseInput.textColors).size +
                        allExtendColorNamedSlots(baseInput.extendColors).size +
                        allCodeHighlightNamedSlots(baseInput.codeHighlightColors).size +
                        allFlowNamedSlots(baseInput.flow).size +
                        4 // InkPackSlotMap: heading, metric, assistant, thinking
                    assertEquals(148, inputSlotCount)

                    val resolved = StyleResolver.resolve(pack, emptyMap(), baseInput, allowGlass = true).colors
                    val schemeSlots = allColorSchemeNamedSlots(resolved.colorScheme)
                    val textSlots = allAppTextNamedSlots(resolved.textColors)
                    val extendSlots = allExtendColorNamedSlots(resolved.extendColors)
                    val codeSlots = allCodeHighlightNamedSlots(resolved.codeHighlightColors)
                    val flowSlots = allFlowNamedSlots(resolved.flow)
                    val inkSlots = allInkNamedSlots(resolved.ink)

                    assertEquals(148, schemeSlots.size + textSlots.size + extendSlots.size + codeSlots.size + flowSlots.size + inkSlots.size)
                    for ((name, color) in schemeSlots + textSlots + extendSlots + codeSlots + flowSlots) {
                        assertNotEquals("${pack.id}/$isDark/$inkId $name must be specified", Color.Unspecified, color)
                    }
                    assertEquals(baseInput.flow, resolved.flow)
                    for ((name, fill) in inkSlots) {
                        if (inkId == InkPackId.STANDARD) {
                            assertTrue("${pack.id}/$isDark/standard ink.$name must be Solid", fill is InkFill.Solid)
                        } else {
                            val grad = fill as InkFill.Gradient
                            assertTrue("${pack.id}/$isDark/$inkId ink.$name stops >= 2", grad.stops.size >= 2)
                            assertEquals(grad.stops.size, grad.stopPositions.size)
                        }
                    }
                }
            }
        }
    }
}
