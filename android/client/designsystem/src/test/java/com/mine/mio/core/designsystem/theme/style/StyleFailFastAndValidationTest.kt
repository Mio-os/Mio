package com.mine.mio.core.designsystem.theme.style

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ColorPresetImportError
import com.mine.mio.core.designsystem.theme.ColorPresetImportErrorCode
import com.mine.mio.core.designsystem.theme.ColorPresetImportResult
import com.mine.mio.core.designsystem.theme.ColorSource
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.InkFill
import com.mine.mio.core.designsystem.theme.InkPackDefinition
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.LocalStyleColors
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.PresetColorEntry
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.resolveInkSlots
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ThemeSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T-A01 ~ T-A04 真入口 Fail-Fast 与注册期 Fail-Closed 校验测试（先红后绿）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StyleFailFastAndValidationTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        StyleSystemBootstrap.resetForTest()
    }

    @After
    fun tearDown() {
        StyleSystemBootstrap.resetForTest()
    }

    private fun fakeExtend(isDark: Boolean): ExtendColors {
        val c = if (isDark) Color(0xFF446688) else Color(0xFF224466)
        return ExtendColors(
            red1 = c, red2 = c, red3 = c, red4 = c, red5 = c, red6 = c, red7 = c, red8 = c, red9 = c, red10 = c,
            orange1 = c, orange2 = c, orange3 = c, orange4 = c, orange5 = c, orange6 = c, orange7 = c, orange8 = c, orange9 = c, orange10 = c,
            green1 = c, green2 = c, green3 = c, green4 = c, green5 = c, green6 = c, green7 = c, green8 = c, green9 = c, green10 = c,
            blue1 = c, blue2 = c, blue3 = c, blue4 = c, blue5 = c, blue6 = c, blue7 = c, blue8 = c, blue9 = c, blue10 = c,
            gray1 = c, gray2 = c, gray3 = c, gray4 = c, gray5 = c, gray6 = c, gray7 = c, gray8 = c, gray9 = c, gray10 = c,
            onScrim = Color.White,
            meshBase = c, meshBlob1 = c, meshBlob2 = c, meshBlob3 = c,
            pillGlowBlue = c, pillGlowRed = c, pillGlowYellow = c, pillGlowGreen = c,
            comfyModel = c, comfyClip = c, comfyVae = c, comfyConditioning = c,
            comfyLatent = c, comfyImage = c, comfyMask = c, comfyVideo = c, comfyFallback = c,
        )
    }

    private fun fakeCode(bodyText: Color): CodeHighlightColors = CodeHighlightColors(
        keyword = Color(0xFFA626A4),
        string = Color(0xFF50A14F),
        number = Color(0xFFC18401),
        comment = Color(0xFF9CA0A4),
        function = Color(0xFF4078F2),
        operator = Color(0xFF0184BC),
        punctuation = Color(0xFF383A42),
        className = Color(0xFFC18401),
        property = Color(0xFFE45649),
        boolean = Color(0xFFC18401),
        variable = Color(0xFFE45649),
        tag = Color(0xFFE45649),
        attrName = Color(0xFFC18401),
        attrValue = Color(0xFF50A14F),
        fallback = bodyText,
    )

    private fun fakeBaseInput(isDark: Boolean = false): BaseColorInput {
        val scheme = if (isDark) darkColorScheme() else lightColorScheme()
        val extend = fakeExtend(isDark)
        return BaseColorInput(
            scheme = scheme,
            textColors = textColors(scheme, extend),
            extendColors = extend,
            codeHighlightColors = fakeCode(scheme.onSurface),
            flow = DesignSystemTestFixtures.fakeFlowColors(isDark),
            ink = DesignSystemTestFixtures.fakeStandardInkPack,
            isDark = isDark,
        )
    }

    private fun fakeSemantics(): CompiledSurfaceSemantics = CompiledSurfaceSemantics(
        supportsGlass = false,
        usesChromaticNavLens = false,
        staticBackdropBlurDp = 0f,
        pageCanvasColor = ColorSpec.Scheme(SchemeColorSlot.Background),
        cardContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
        insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer),
        dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
        dividerColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
        badgeContentColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
        etchedDividerDark = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
        etchedDividerLight = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
        selectedCardContentColor = ColorSpec.Scheme(SchemeColorSlot.OnPrimaryContainer),
        fieldContainerColor = ColorSpec.Absolute(0x00000000L),
        fieldBorderColor = ColorSpec.Scheme(SchemeColorSlot.Outline),
        fieldFocusedBorderColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
        fieldReadOnlyBorderColor = ColorSpec.WithAlpha(ColorSpec.Scheme(SchemeColorSlot.Outline), 0.6f),
        userBubbleNeutralOnSurface = false,
    )

    private fun validPack(
        id: String = "fake_primary",
        label: String = "Fake Primary",
        description: String = "Minimal fake pack for contract verification",
        capabilities: Set<StyleCapability> = setOf(StyleCapability.Wallpaper, StyleCapability.InkPack),
        tokens: StylePackTokens = DesignSystemTestFixtures.fakeTokens(),
        namedColors: Map<String, Color> = emptyMap(),
        slotOverride: ((SurfaceSlot) -> SurfaceSpec?)? = null,
        blurDp: Float = 0f,
    ): StylePack = StylePack(
        id = id,
        label = label,
        description = description,
        colorPolicy = ColorPolicy.Full,
        capabilities = capabilities,
        tuningSchema = StyleTuningSchema.Empty,
        tokens = tokens,
        chromeBlurTarget = ChromeBlurTarget.None,
        resolveColors = { baseInput, _ ->
            val resolvedText = textColors(baseInput.scheme, baseInput.extendColors)
            ResolvedStyleColors(
                colorScheme = baseInput.scheme,
                textColors = resolvedText,
                extendColors = baseInput.extendColors,
                codeHighlightColors = baseInput.codeHighlightColors,
                flow = baseInput.flow,
                ink = resolveInkSlots(baseInput.ink, baseInput.isDark, resolvedText.primary, resolvedText.secondary),
                namedColors = namedColors,
            )
        },
        surfaceCompiler = { _, _, _, _ ->
            val map = LinkedHashMap<SurfaceSlot, SurfaceSpec>()
            for (slot in SurfaceSlot.entries) {
                val spec = if (slotOverride != null) {
                    slotOverride(slot)
                } else {
                    SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.Surface)))
                }
                if (spec != null) {
                    map[slot] = spec
                }
            }
            val pack = SurfaceSpecPack(map)
            CompiledSurfacePack(
                glassAllowedSlots = pack,
                opaqueFallbackSlots = pack,
                semantics = fakeSemantics().copy(staticBackdropBlurDp = blurDp),
            )
        },
        previewCard = { _ -> },
        iconPack = TestIconPack(),
        controlRenderer = TestControlRenderer(),
        compositeRenderer = TestCompositeRenderer(),
        chromeRenderer = TestPageChromeRenderer(),
        chatStageRenderer = TestChatStageRenderer(),
    )

    private fun initializeMinimalBootstrap(primaryId: String = "fake_primary") {
        val colorSource = object : ColorSource {
            override fun resolveBaseColorInput(
                context: android.content.Context?,
                themeId: String,
                customThemes: List<CustomTheme>,
                dynamicColor: Boolean,
                isDark: Boolean,
                inkPackId: String,
            ): BaseColorInput = fakeBaseInput(isDark)
        }
        val colorCatalog = object : ColorCatalogFacade {
            override fun presets(): List<PresetColorEntry> = emptyList()
            override fun findPreset(id: String): PresetColorEntry? = null
            override fun inkPacks(): List<InkPackDefinition> = listOf(DesignSystemTestFixtures.fakeStandardInkPack)
            override fun findInkPack(id: String): InkPackDefinition? =
                if (id == InkPackId.STANDARD) DesignSystemTestFixtures.fakeStandardInkPack else null
            override fun importColorPresetJson(rawJson: String): ColorPresetImportResult =
                ColorPresetImportResult.Failure(
                    listOf(ColorPresetImportError("$", ColorPresetImportErrorCode.INVALID_JSON, "Fake")),
                )
            override fun bakeCustomTheme(theme: CustomTheme): CustomTheme = theme
            override fun decodeFrozenScheme(theme: CustomTheme, isDark: Boolean) = null
            override fun decodeSchemeArgb(argbList: List<Long>) = lightColorScheme()
            override fun encodeSchemeArgb(scheme: androidx.compose.material3.ColorScheme): List<Long> = emptyList()
            override fun resolveBaseColorInput(
                context: android.content.Context?,
                themeSettings: ThemeSettings,
                isDark: Boolean,
                inkPackId: String,
            ): BaseColorInput = fakeBaseInput(isDark)
        }
        val devController = object : DevStylePackController {
            override val isAvailable: Boolean = false
            override val enabled: StateFlow<Boolean> = MutableStateFlow(false)
            override fun setEnabled(enable: Boolean) = Unit
        }
        StyleSystemBootstrap.initialize(
            colorSource = colorSource,
            colorCatalog = colorCatalog,
            devController = devController,
            primaryPackId = primaryId,
            builtInPacks = listOf(validPack(id = primaryId)),
            reservedLegacyIds = setOf("mio_classic"),
        )
    }

    @Test
    fun tA01_unbootstrappedProvideMioStyleHostFailsFastInRealRuntime() {
        val ex = assertThrows(IllegalStateException::class.java) {
            compose.setContent {
                CompositionLocalProvider(LocalInspectionMode provides false) {
                    ProvideMioStyleHost(
                        themeSettings = ThemeSettings(),
                        effectSettings = EffectSettings(),
                        isDark = false,
                    ) {}
                }
            }
            compose.waitForIdle()
        }
        assertTrue(
            "Expected uninitialized bootstrap message, got: ${ex.message}",
            ex.message.orEmpty().contains("StyleSystemBootstrap", ignoreCase = true) ||
                ex.message.orEmpty().contains("initialize", ignoreCase = true),
        )
    }

    @Test
    fun tA02a_readingLocalStyleColorsWithoutHostFailsFast() {
        val ex = assertThrows(IllegalStateException::class.java) {
            compose.setContent {
                CompositionLocalProvider(LocalInspectionMode provides false) {
                    LocalStyleColors.current
                }
            }
            compose.waitForIdle()
        }
        val msg = ex.message.orEmpty()
        assertTrue(
            "Expected LocalStyleColors fail-fast message (not Compose setContent error), got: $msg",
            !msg.contains("has already set content", ignoreCase = true) &&
                msg.contains("No StyleColors provided", ignoreCase = true),
        )
    }

    @Test
    fun tA02b_readingLocalMioStyleKitWithoutHostFailsFast() {
        val ex = assertThrows(IllegalStateException::class.java) {
            compose.setContent {
                CompositionLocalProvider(LocalInspectionMode provides false) {
                    LocalMioStyleKit.current
                }
            }
            compose.waitForIdle()
        }
        val msg = ex.message.orEmpty()
        assertTrue(
            "Expected LocalMioStyleKit fail-fast message (not Compose setContent error), got: $msg",
            !msg.contains("has already set content", ignoreCase = true) &&
                msg.contains("No StylePack provided", ignoreCase = true),
        )
    }

    @Test
    fun tA02c_readingLocalSurfaceEngineWithoutHostFailsFast() {
        val ex = assertThrows(IllegalStateException::class.java) {
            compose.setContent {
                CompositionLocalProvider(LocalInspectionMode provides false) {
                    LocalSurfaceEngine.current
                }
            }
            compose.waitForIdle()
        }
        val msg = ex.message.orEmpty()
        assertTrue(
            "Expected LocalSurfaceEngine fail-fast message (not Compose setContent error), got: $msg",
            !msg.contains("has already set content", ignoreCase = true) &&
                msg.contains("No SurfaceEngine provided", ignoreCase = true),
        )
    }

    @Test
    fun tA03_colorSpecNamedMissingKeyFailsFastWithKeyName() {
        val ex = assertThrows(IllegalStateException::class.java) {
            compose.setContent {
                CompositionLocalProvider(LocalInspectionMode provides false) {
                    resolveColorSpec(
                        spec = ColorSpec.Named("pack.missing.slot"),
                        namedColors = emptyMap(),
                        packId = "fake_pack",
                    )
                }
            }
            compose.waitForIdle()
        }
        assertTrue(
            "Expected error message to contain missing key name 'pack.missing.slot', got: ${ex.message}",
            ex.message.orEmpty().contains("pack.missing.slot"),
        )
    }

    @Test
    fun tA04_registryRejectsMalformedOrIncompletePacksFailClosedWithoutMutatingState() {
        initializeMinimalBootstrap(primaryId = "fake_primary")
        val revBefore = StylePackRegistry.revision.value
        val visibleBefore = StylePackRegistry.allVisible(includeDebug = true).map { it.id }

        val invalidPacks = listOf(
            validPack(id = "   "),
            validPack(id = " leading_space"),
            validPack(id = "trailing_space "),
            validPack(id = "mio_classic"),
            validPack(id = "__proto__"),
            validPack(id = "fake_primary"),
            validPack(
                id = "missing_slot_pack",
                slotOverride = { slot ->
                    if (slot == SurfaceSlot.Badge) null else SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.Surface)))
                },
            ),
            validPack(
                id = "missing_named_color_pack",
                namedColors = emptyMap(),
                slotOverride = { slot ->
                    if (slot == SurfaceSlot.Card) {
                        SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Named("undeclared.key")))
                    } else {
                        SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.Surface)))
                    }
                },
            ),
            validPack(
                id = "nan_blur_pack",
                blurDp = Float.NaN,
            ),
        )

        for (bad in invalidPacks) {
            assertThrows(
                "Expected StylePackValidationException for pack id='${bad.id}'",
                StylePackValidationException::class.java,
            ) {
                StylePackRegistry.register(bad)
            }
        }

        assertEquals("Failed registrations must not bump revision", revBefore, StylePackRegistry.revision.value)
        assertEquals(
            "Failed registrations must not mutate visible packs",
            visibleBefore,
            StylePackRegistry.allVisible(includeDebug = true).map { it.id },
        )
    }

    @Test
    fun reviewI1_bootstrapIdempotentReentryAndResetResetsDevControllerAndFailsFastAllFacades() {
        val enabledFlow = MutableStateFlow(false)
        val statefulDevController = object : DevStylePackController {
            override val isAvailable: Boolean = true
            override val enabled: StateFlow<Boolean> = enabledFlow
            override fun setEnabled(enable: Boolean) {
                enabledFlow.value = enable
            }
        }
        val colorSource = object : ColorSource {
            override fun resolveBaseColorInput(
                context: android.content.Context?,
                themeId: String,
                customThemes: List<CustomTheme>,
                dynamicColor: Boolean,
                isDark: Boolean,
                inkPackId: String,
            ): BaseColorInput = fakeBaseInput(isDark)
        }
        val colorCatalog = object : ColorCatalogFacade {
            override fun presets(): List<PresetColorEntry> = emptyList()
            override fun findPreset(id: String): PresetColorEntry? = null
            override fun inkPacks(): List<InkPackDefinition> = listOf(DesignSystemTestFixtures.fakeStandardInkPack)
            override fun findInkPack(id: String): InkPackDefinition? =
                if (id == InkPackId.STANDARD) DesignSystemTestFixtures.fakeStandardInkPack else null
            override fun importColorPresetJson(rawJson: String): ColorPresetImportResult =
                ColorPresetImportResult.Failure(
                    listOf(ColorPresetImportError("$", ColorPresetImportErrorCode.INVALID_JSON, "Fake")),
                )
            override fun bakeCustomTheme(theme: CustomTheme): CustomTheme = theme
            override fun decodeFrozenScheme(theme: CustomTheme, isDark: Boolean) = null
            override fun decodeSchemeArgb(argbList: List<Long>) = lightColorScheme()
            override fun encodeSchemeArgb(scheme: androidx.compose.material3.ColorScheme): List<Long> = emptyList()
            override fun resolveBaseColorInput(
                context: android.content.Context?,
                themeSettings: ThemeSettings,
                isDark: Boolean,
                inkPackId: String,
            ): BaseColorInput = fakeBaseInput(isDark)
        }
        val primary = validPack(id = "custom_atomic_primary")

        StyleSystemBootstrap.initialize(
            colorSource = colorSource,
            colorCatalog = colorCatalog,
            devController = statefulDevController,
            primaryPackId = primary.id,
            builtInPacks = listOf(primary),
        )
        // Idempotent re-entry with identical parameters succeeds
        StyleSystemBootstrap.initialize(
            colorSource = colorSource,
            colorCatalog = colorCatalog,
            devController = statefulDevController,
            primaryPackId = primary.id,
            builtInPacks = listOf(primary),
        )
        assertTrue(StyleSystemBootstrap.isInitialized)
        statefulDevController.setEnabled(true)
        assertTrue(statefulDevController.enabled.value)

        // Mismatched re-entry fails fast
        assertThrows(IllegalStateException::class.java) {
            StyleSystemBootstrap.initialize(
                colorSource = colorSource,
                colorCatalog = colorCatalog,
                devController = statefulDevController,
                primaryPackId = "different_primary",
                builtInPacks = listOf(validPack(id = "different_primary")),
            )
        }

        // Reset clears devController enabled state and fails fast all three facades
        StyleSystemBootstrap.resetForTest()
        assertFalse("StyleSystemBootstrap.resetForTest must reset devController enabled state", statefulDevController.enabled.value)
        assertFalse(StyleSystemBootstrap.isInitialized)
        assertThrows(IllegalStateException::class.java) { StyleSystemBootstrap.colorSource }
        assertThrows(IllegalStateException::class.java) { StyleSystemBootstrap.colorCatalog }
        assertThrows(IllegalStateException::class.java) { StyleSystemBootstrap.devController }
        assertThrows(IllegalStateException::class.java) { StylePackRegistry.primaryPackId }
    }

    @Test
    fun reviewI2_registerBeforeInitFailsFastAndCustomPrimaryPackResolvesBlankAndReservedLegacyId() {
        assertThrows(IllegalStateException::class.java) {
            StylePackRegistry.register(validPack(id = "pre_init_pack"))
        }

        initializeMinimalBootstrap(primaryId = "custom_primary_pack")
        // 注册一个 id 恰好等于 "mio_floating" 的自定义包：
        // 若 resolve() 仍走旧硬编码回落到 "mio_floating"，以下空白/保留旧 ID 断言必红
        val defaultIdCustomPack = validPack(id = "mio_floating")
        StylePackRegistry.register(defaultIdCustomPack)
        assertEquals("custom_primary_pack", StylePackRegistry.resolve("").id)
        assertEquals("custom_primary_pack", StylePackRegistry.resolve("   ").id)
        assertEquals("custom_primary_pack", StylePackRegistry.resolve("mio_classic").id)
        assertEquals("custom_primary_pack", StylePackRegistry.resolve("unknown_pack_id").id)
        assertEquals(defaultIdCustomPack.id, StylePackRegistry.resolve(defaultIdCustomPack.id).id)

        // 先存在同名自定义包，再通过 initializeBuiltIns 覆盖注册同名内置包：customRegistry 残留必须被清除，allVisible 零重复
        StylePackRegistry.initializeBuiltIns(
            primaryPackId = "custom_primary_pack",
            packs = listOf(validPack(id = "custom_primary_pack"), defaultIdCustomPack),
        )
        val visibleIds = StylePackRegistry.allVisible(includeDebug = true).map { it.id }
        assertEquals("allVisible must never emit duplicate ids", visibleIds.distinct(), visibleIds)
        assertEquals(listOf("custom_primary_pack", defaultIdCustomPack.id), visibleIds)
    }

    @Test
    fun reviewI4_validatorRejectsNonFiniteAlphaOutOfRangeAlphaSingleColorGradientAndInvalidTokens() {
        initializeMinimalBootstrap(primaryId = "fake_primary")
        val c1 = ColorSpec.Absolute(0xFF112233)
        val c2 = ColorSpec.Absolute(0xFF445566)
        fun cardPack(id: String, spec: SurfaceSpec): StylePack = validPack(
            id = id,
            slotOverride = { slot ->
                if (slot == SurfaceSlot.Card) spec else SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.Surface)))
            },
        )

        val badPacks = listOf(
            cardPack("bad_stroke_nan_alpha", SurfaceSpec(stroke = StrokeSpec(widthDp = 1f, color = c1, alpha = Float.NaN))),
            cardPack("bad_stroke_oob_alpha", SurfaceSpec(stroke = StrokeSpec(widthDp = 1f, color = c1, alpha = 1.5f))),
            cardPack("bad_shadow_oob_alpha", SurfaceSpec(outerShadows = listOf(ShadowLayerSpec(radiusDp = 4f, color = c1, alpha = 2f)))),
            cardPack("bad_shadow_inf_spread", SurfaceSpec(innerShadows = listOf(ShadowLayerSpec(radiusDp = 4f, spreadDp = Float.POSITIVE_INFINITY, color = c1)))),
            cardPack("bad_rim_uniform_alpha", SurfaceSpec(rimStroke = RimStrokeSpec.Uniform(widthDp = 1f, color = c1, alpha = -0.1f))),
            cardPack("bad_rim_bevel_angle", SurfaceSpec(rimStroke = RimStrokeSpec.DirectionalBevel(widthDp = 1f, lightColor = c1, darkColor = c2, angleDeg = Float.NaN))),
            cardPack("bad_rim_bevel_alpha", SurfaceSpec(rimStroke = RimStrokeSpec.DirectionalBevel(widthDp = 1f, lightColor = c1, darkColor = c2, alpha = Float.NaN))),
            cardPack("bad_image_overlay_alpha", SurfaceSpec(fill = FillSpec.Image(source = ImageSource.Uri("x"), overlayAlpha = 1.5f))),
            cardPack("bad_gradient_single_color", SurfaceSpec(fill = FillSpec.Gradient(colors = listOf(c1), stops = emptyList(), angleDeg = 0f))),
            cardPack("bad_gradient_stops_mismatch", SurfaceSpec(fill = FillSpec.Gradient(colors = listOf(c1, c2), stops = listOf(0.5f), angleDeg = 0f))),
            cardPack("bad_gradient_stop_oob", SurfaceSpec(fill = FillSpec.Gradient(colors = listOf(c1, c2), stops = listOf(0f, 1.2f), angleDeg = 0f))),
            cardPack("bad_gradient_nan_angle", SurfaceSpec(fill = FillSpec.Gradient(colors = listOf(c1, c2), stops = emptyList(), angleDeg = Float.NaN))),
            validPack(id = "bad_spacing_neg", tokens = DesignSystemTestFixtures.fakeTokens(spacing = DesignSystemTestFixtures.fakeSpacing(m = (-4).dp))),
            validPack(id = "bad_icon_nan", tokens = DesignSystemTestFixtures.fakeTokens(icons = DesignSystemTestFixtures.fakeIcons(sm = Float.NaN.dp))),
            validPack(id = "bad_control_neg", tokens = DesignSystemTestFixtures.fakeTokens(controls = DesignSystemTestFixtures.fakeControls(heightSm = (-1).dp))),
            validPack(id = "bad_border_inf", tokens = DesignSystemTestFixtures.fakeTokens(borders = DesignSystemTestFixtures.fakeBorders(hairline = Float.POSITIVE_INFINITY.dp))),
            validPack(id = "bad_press_scale_nan", tokens = DesignSystemTestFixtures.fakeTokens(motion = DesignSystemTestFixtures.fakeMotion(pressFeedback = PressFeedback.Scale(Float.NaN)))),
            validPack(id = "bad_press_scale_zero", tokens = DesignSystemTestFixtures.fakeTokens(motion = DesignSystemTestFixtures.fakeMotion(pressFeedback = PressFeedback.Scale(0f)))),
            validPack(id = "bad_press_offset_nan", tokens = DesignSystemTestFixtures.fakeTokens(motion = DesignSystemTestFixtures.fakeMotion(pressFeedback = PressFeedback.HardOffset(dx = Float.NaN.dp)))),
            cardPack("bad_blend_oob", SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Blend(c1, c2, 1.5f)))),
        )

        for (bad in badPacks) {
            assertThrows(
                "Expected StylePackValidationException for '${bad.id}'",
                StylePackValidationException::class.java,
            ) {
                StylePackRegistry.register(bad)
            }
        }
    }

    @Test
    fun reviewI5_resolveGlassBorderWithoutStyleHostFailsFast() {
        val ex = assertThrows(IllegalStateException::class.java) {
            compose.setContent {
                CompositionLocalProvider(LocalInspectionMode provides false) {
                    resolveColorSpec(
                        spec = ColorSpec.GlassBorder,
                        namedColors = emptyMap(),
                        packId = "fake_pack",
                    )
                }
            }
            compose.waitForIdle()
        }
        val msg = ex.message.orEmpty()
        assertTrue(
            "Expected LocalStyleColors fail-fast message, got: $msg",
            !msg.contains("has already set content", ignoreCase = true) &&
                msg.contains("No StyleColors provided", ignoreCase = true),
        )
    }

    @Test
    fun wave1_validatorRejectsUnspecifiedFlowInvalidInkGradientAndLockedFlowOrInkLeak() {
        initializeMinimalBootstrap(primaryId = "fake_primary")
        val base = validPack(id = "base_ok")

        val badFlowPack = base.copy(
            id = "bad_flow_unspecified",
            resolveColors = { input, tuning ->
                val ok = base.resolveColors(input, tuning)
                ok.copy(flow = ok.flow.copy(pinGlow = Color.Unspecified))
            },
        )
        val badInkPack = base.copy(
            id = "bad_ink_single_stop",
            resolveColors = { input, tuning ->
                val ok = base.resolveColors(input, tuning)
                ok.copy(
                    ink = ok.ink.copy(
                        heading = InkFill.Gradient(
                            stops = listOf(Color.Red),
                            stopPositions = listOf(0f),
                            angleDeg = 110f,
                            fallback = Color.Black,
                        ),
                    ),
                )
            },
        )
        val lockedLeakingFlowPack = base.copy(
            id = "locked_leaking_flow",
            colorPolicy = ColorPolicy.Locked,
            capabilities = emptySet(),
            resolveColors = { input, _ ->
                val fixed = fakeBaseInput(input.isDark)
                val resolvedText = textColors(fixed.scheme, fixed.extendColors)
                ResolvedStyleColors(
                    colorScheme = fixed.scheme,
                    textColors = resolvedText,
                    extendColors = fixed.extendColors,
                    codeHighlightColors = fixed.codeHighlightColors,
                    flow = input.flow,
                    ink = resolveInkSlots(fixed.ink, fixed.isDark, resolvedText.primary, resolvedText.secondary),
                    namedColors = emptyMap(),
                )
            },
        )
        val lockedLeakingInkPack = base.copy(
            id = "locked_leaking_ink",
            colorPolicy = ColorPolicy.Locked,
            capabilities = emptySet(),
            resolveColors = { input, _ ->
                val fixed = fakeBaseInput(input.isDark)
                val resolvedText = textColors(fixed.scheme, fixed.extendColors)
                ResolvedStyleColors(
                    colorScheme = fixed.scheme,
                    textColors = resolvedText,
                    extendColors = fixed.extendColors,
                    codeHighlightColors = fixed.codeHighlightColors,
                    flow = fixed.flow,
                    ink = resolveInkSlots(input.ink, input.isDark, resolvedText.primary, resolvedText.secondary),
                    namedColors = emptyMap(),
                )
            },
        )

        val badNonMonotonicInkPack = base.copy(
            id = "bad_ink_non_monotonic_stops",
            resolveColors = { input, tuning ->
                val ok = base.resolveColors(input, tuning)
                ok.copy(
                    ink = ok.ink.copy(
                        heading = InkFill.Gradient(
                            stops = listOf(Color.Red, Color.Green, Color.Blue),
                            stopPositions = listOf(0f, 0.8f, 0.4f),
                            angleDeg = 110f,
                            fallback = Color.Black,
                        ),
                    ),
                )
            },
        )
        val lockedLeakingTextPack = base.copy(
            id = "locked_leaking_text",
            colorPolicy = ColorPolicy.Locked,
            capabilities = emptySet(),
            resolveColors = { input, _ ->
                val fixed = fakeBaseInput(input.isDark)
                ResolvedStyleColors(
                    colorScheme = fixed.scheme,
                    textColors = input.textColors,
                    extendColors = fixed.extendColors,
                    codeHighlightColors = fixed.codeHighlightColors,
                    flow = fixed.flow,
                    ink = resolveInkSlots(fixed.ink, fixed.isDark, fixed.textColors.primary, fixed.textColors.secondary),
                    namedColors = emptyMap(),
                )
            },
        )
        val lockedLeakingNamedPack = base.copy(
            id = "locked_leaking_named",
            colorPolicy = ColorPolicy.Locked,
            capabilities = emptySet(),
            resolveColors = { input, _ ->
                val fixed = fakeBaseInput(input.isDark)
                ResolvedStyleColors(
                    colorScheme = fixed.scheme,
                    textColors = fixed.textColors,
                    extendColors = fixed.extendColors,
                    codeHighlightColors = fixed.codeHighlightColors,
                    flow = fixed.flow,
                    ink = resolveInkSlots(fixed.ink, fixed.isDark, fixed.textColors.primary, fixed.textColors.secondary),
                    namedColors = mapOf("leak.primary" to input.scheme.primary),
                )
            },
        )
        val lockedLeakingCodeKeywordPack = base.copy(
            id = "locked_leaking_code_keyword",
            colorPolicy = ColorPolicy.Locked,
            capabilities = emptySet(),
            resolveColors = { input, _ ->
                val fixed = fakeBaseInput(input.isDark)
                ResolvedStyleColors(
                    colorScheme = fixed.scheme,
                    textColors = fixed.textColors,
                    extendColors = fixed.extendColors,
                    codeHighlightColors = fixed.codeHighlightColors.copy(keyword = input.codeHighlightColors.keyword),
                    flow = fixed.flow,
                    ink = resolveInkSlots(fixed.ink, fixed.isDark, fixed.textColors.primary, fixed.textColors.secondary),
                    namedColors = emptyMap(),
                )
            },
        )

        for (bad in listOf(
            badFlowPack,
            badInkPack,
            badNonMonotonicInkPack,
            lockedLeakingFlowPack,
            lockedLeakingInkPack,
            lockedLeakingTextPack,
            lockedLeakingNamedPack,
            lockedLeakingCodeKeywordPack,
        )) {
            assertThrows(
                "Expected StylePackValidationException for '${bad.id}'",
                StylePackValidationException::class.java,
            ) {
                StylePackRegistry.register(bad)
            }
        }
    }

    @Test
    fun t2_stylePackRendererSlotsAreCompileTimeNonOptionalAndLocalMioIconPackFailsFast() {
        val constructors = StylePack::class.constructors
        assertEquals("StylePack must expose a single primary constructor", 1, constructors.size)
        val paramsByName = constructors.single().parameters.associateBy { it.name }
        val requiredRenderers = listOf(
            "iconPack",
            "controlRenderer",
            "compositeRenderer",
            "chromeRenderer",
            "chatStageRenderer",
        )
        for (paramName in requiredRenderers) {
            val param = requireNotNull(paramsByName[paramName]) {
                "StylePack primary constructor missing required renderer param '$paramName'"
            }
            assertFalse(
                "Wave 6 T2: StylePack.$paramName must be compile-time non-optional (isOptional == false)",
                param.isOptional,
            )
            assertFalse(
                "Wave 6 T2: StylePack.$paramName must be non-nullable",
                param.type.isMarkedNullable,
            )
        }

        val iconEx = assertThrows(IllegalStateException::class.java) {
            compose.setContent {
                CompositionLocalProvider(LocalInspectionMode provides false) {
                    LocalMioIconPack.current
                }
            }
            compose.waitForIdle()
        }
        assertTrue(
            "Expected LocalMioIconPack fail-fast message, got: ${iconEx.message}",
            iconEx.message.orEmpty().contains("LocalMioIconPack", ignoreCase = true),
        )
    }
}
