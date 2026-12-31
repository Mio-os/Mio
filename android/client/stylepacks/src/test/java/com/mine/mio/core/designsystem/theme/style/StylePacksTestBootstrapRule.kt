package com.mine.mio.core.designsystem.theme.style

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.color.darkCodeHighlightColors
import com.mine.mio.core.color.darkExtendColors
import com.mine.mio.core.color.darkFlowColors
import com.mine.mio.core.color.frozenColorScheme
import com.mine.mio.core.color.lightCodeHighlightColors
import com.mine.mio.core.color.lightExtendColors
import com.mine.mio.core.color.lightFlowColors
import com.mine.mio.core.color.resolveBuiltInInkPack
import com.mine.mio.core.color.withBakedSchemes
import com.mine.mio.core.designsystem.theme.AppTextColors
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.BaseFlowColors
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.InkFill
import com.mine.mio.core.designsystem.theme.InkPackDefinition
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.ResolvedInkColors
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.designsystem.theme.resolveInkSlots
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSpec
import com.mine.mio.core.model.ThemeVariant
import org.junit.Assert.assertEquals
import org.junit.rules.TestWatcher
import org.junit.runner.Description

fun passthroughTestResolveColors(
    baseInput: BaseColorInput,
    @Suppress("UNUSED_PARAMETER") tuning: Map<String, StyleTuningValue>,
): ResolvedStyleColors {
    val resolvedText = textColors(baseInput.scheme, baseInput.extendColors)
    return ResolvedStyleColors(
        colorScheme = baseInput.scheme,
        textColors = resolvedText,
        extendColors = baseInput.extendColors,
        codeHighlightColors = baseInput.codeHighlightColors.copy(fallback = baseInput.scheme.onSurface),
        flow = baseInput.flow,
        ink = resolveInkSlots(baseInput.ink, baseInput.isDark, resolvedText.primary, resolvedText.secondary),
        namedColors = emptyMap(),
    )
}

fun testCompiledSemantics(supportsGlass: Boolean = false): CompiledSurfaceSemantics = CompiledSurfaceSemantics(
    supportsGlass = supportsGlass,
    usesChromaticNavLens = false,
    staticBackdropBlurDp = 0f,
    pageCanvasColor = ColorSpec.Scheme(SchemeColorSlot.Background),
    cardContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLowest),
    insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer),
    dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
    dividerColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
    badgeContentColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
    etchedDividerDark = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
    etchedDividerLight = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
    userBubbleNeutralOnSurface = false,
    selectedCardContentColor = ColorSpec.Scheme(SchemeColorSlot.OnPrimaryContainer),
    fieldContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLowest),
    fieldBorderColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
    fieldFocusedBorderColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
    fieldReadOnlyBorderColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
)

/**
 * `:client:stylepacks` 测试统一装配规则：每用例前调用 `StyleSystemBootstrap.initialize(...)` 注入真实
 * L1 色彩源 + 4 套内置正式包 + 变体控制器，用例结束清理注册表状态防跨用例污染。
 */
class StylePacksTestBootstrapRule : TestWatcher() {
    override fun starting(description: Description) {
        initStylePacksBootstrap()
    }

    override fun finished(description: Description) {
        StyleSystemBootstrap.resetForTest()
    }
}

fun initStylePacksBootstrap() {
    StyleSystemBootstrap.resetForTest()
    StyleSystemBootstrap.initialize(
        colorSource = AndroidColorSource,
        colorCatalog = AndroidColorCatalogFacade,
        devController = MioBuiltInStylePacks.devController(),
        primaryPackId = MioBuiltInStylePacks.PRIMARY_PACK_ID,
        builtInPacks = MioBuiltInStylePacks.builtIn,
        reservedLegacyIds = MioBuiltInStylePacks.RESERVED_LEGACY_IDS,
    )
}

fun buildPresetBaseColorInput(
    presetIndex: Int = 0,
    isDark: Boolean = false,
    inkPackId: String = InkPackId.STANDARD,
): BaseColorInput {
    val scheme = PresetThemes[presetIndex].getColorScheme(isDark)
    val extend = if (isDark) darkExtendColors() else lightExtendColors()
    return BaseColorInput(
        scheme = scheme,
        textColors = textColors(scheme, extend),
        extendColors = extend,
        codeHighlightColors = if (isDark) darkCodeHighlightColors(scheme.onSurface) else lightCodeHighlightColors(scheme.onSurface),
        flow = if (isDark) darkFlowColors() else lightFlowColors(),
        ink = resolveBuiltInInkPack(inkPackId),
        isDark = isDark,
    )
}

fun buildMcuSeedBaseColorInput(
    seedArgb: Long,
    isDark: Boolean,
    textColorsOverride: AppTextColors? = null,
    extendOverride: ExtendColors? = null,
    codeHighlightOverride: CodeHighlightColors? = null,
    flowOverride: BaseFlowColors? = null,
    inkOverride: InkPackDefinition? = null,
): BaseColorInput {
    val baked = CustomTheme(
        id = "seed_${seedArgb.toString(16)}",
        name = "Seed",
        colorMode = ThemeColorMode.One,
        spec = ThemeSpec.Spec2025,
        variant = ThemeVariant.TonalSpot,
        seedColorsArgb = listOf(seedArgb),
        contrastLevel = 0.0,
    ).withBakedSchemes()
    val scheme = requireNotNull(baked.frozenColorScheme(isDark)) {
        "Failed to bake MCU scheme for seed=0x${seedArgb.toString(16)}, dark=$isDark"
    }
    val extend = extendOverride ?: if (isDark) darkExtendColors() else lightExtendColors()
    return BaseColorInput(
        scheme = scheme,
        textColors = textColorsOverride ?: textColors(scheme, extend),
        extendColors = extend,
        codeHighlightColors = codeHighlightOverride
            ?: if (isDark) darkCodeHighlightColors(scheme.onSurface) else lightCodeHighlightColors(scheme.onSurface),
        flow = flowOverride ?: if (isDark) darkFlowColors() else lightFlowColors(),
        ink = inkOverride ?: resolveBuiltInInkPack(InkPackId.STANDARD),
        isDark = isDark,
    )
}

fun uniformTextColors(color: Color): AppTextColors = AppTextColors(
    primary = color,
    secondary = color,
    tertiary = color,
    disabled = color,
    link = color,
    danger = color,
    success = color,
    warning = color,
)

fun uniformFlowColors(color: Color): BaseFlowColors = BaseFlowColors(
    active = color,
    wait = color,
    thinking = color,
    subagent = color,
    pinGlow = color,
)

fun uniformExtendColors(color: Color): ExtendColors = ExtendColors(
    red1 = color, red2 = color, red3 = color, red4 = color, red5 = color,
    red6 = color, red7 = color, red8 = color, red9 = color, red10 = color,
    orange1 = color, orange2 = color, orange3 = color, orange4 = color, orange5 = color,
    orange6 = color, orange7 = color, orange8 = color, orange9 = color, orange10 = color,
    green1 = color, green2 = color, green3 = color, green4 = color, green5 = color,
    green6 = color, green7 = color, green8 = color, green9 = color, green10 = color,
    blue1 = color, blue2 = color, blue3 = color, blue4 = color, blue5 = color,
    blue6 = color, blue7 = color, blue8 = color, blue9 = color, blue10 = color,
    gray1 = color, gray2 = color, gray3 = color, gray4 = color, gray5 = color,
    gray6 = color, gray7 = color, gray8 = color, gray9 = color, gray10 = color,
    onScrim = color,
    meshBase = color, meshBlob1 = color, meshBlob2 = color, meshBlob3 = color,
    pillGlowBlue = color, pillGlowRed = color, pillGlowYellow = color, pillGlowGreen = color,
    comfyModel = color, comfyClip = color, comfyVae = color, comfyConditioning = color,
    comfyLatent = color, comfyImage = color, comfyMask = color, comfyVideo = color,
    comfyFallback = color,
)

fun uniformCodeHighlightColors(color: Color): CodeHighlightColors = CodeHighlightColors(
    keyword = color, string = color, number = color, comment = color,
    function = color, operator = color, punctuation = color, className = color,
    property = color, boolean = color, variable = color, tag = color,
    attrName = color, attrValue = color, fallback = color,
)

fun allColorSchemeNamedSlots(scheme: ColorScheme): List<Pair<String, Color>> =
    ThemeColorSlot.entries.map { slot -> slot.name to slot.read(scheme) }

fun allExtendColorNamedSlots(e: ExtendColors): List<Pair<String, Color>> = listOf(
    "red1" to e.red1, "red2" to e.red2, "red3" to e.red3, "red4" to e.red4, "red5" to e.red5,
    "red6" to e.red6, "red7" to e.red7, "red8" to e.red8, "red9" to e.red9, "red10" to e.red10,
    "orange1" to e.orange1, "orange2" to e.orange2, "orange3" to e.orange3, "orange4" to e.orange4, "orange5" to e.orange5,
    "orange6" to e.orange6, "orange7" to e.orange7, "orange8" to e.orange8, "orange9" to e.orange9, "orange10" to e.orange10,
    "green1" to e.green1, "green2" to e.green2, "green3" to e.green3, "green4" to e.green4, "green5" to e.green5,
    "green6" to e.green6, "green7" to e.green7, "green8" to e.green8, "green9" to e.green9, "green10" to e.green10,
    "blue1" to e.blue1, "blue2" to e.blue2, "blue3" to e.blue3, "blue4" to e.blue4, "blue5" to e.blue5,
    "blue6" to e.blue6, "blue7" to e.blue7, "blue8" to e.blue8, "blue9" to e.blue9, "blue10" to e.blue10,
    "gray1" to e.gray1, "gray2" to e.gray2, "gray3" to e.gray3, "gray4" to e.gray4, "gray5" to e.gray5,
    "gray6" to e.gray6, "gray7" to e.gray7, "gray8" to e.gray8, "gray9" to e.gray9, "gray10" to e.gray10,
    "onScrim" to e.onScrim, "meshBase" to e.meshBase, "meshBlob1" to e.meshBlob1, "meshBlob2" to e.meshBlob2, "meshBlob3" to e.meshBlob3,
    "pillGlowBlue" to e.pillGlowBlue, "pillGlowRed" to e.pillGlowRed, "pillGlowYellow" to e.pillGlowYellow, "pillGlowGreen" to e.pillGlowGreen,
    "comfyModel" to e.comfyModel, "comfyClip" to e.comfyClip, "comfyVae" to e.comfyVae, "comfyConditioning" to e.comfyConditioning,
    "comfyLatent" to e.comfyLatent, "comfyImage" to e.comfyImage, "comfyMask" to e.comfyMask, "comfyVideo" to e.comfyVideo, "comfyFallback" to e.comfyFallback,
)

fun allCodeHighlightNamedSlots(c: CodeHighlightColors): List<Pair<String, Color>> = listOf(
    "keyword" to c.keyword, "string" to c.string, "number" to c.number, "comment" to c.comment,
    "function" to c.function, "operator" to c.operator, "punctuation" to c.punctuation, "className" to c.className,
    "property" to c.property, "boolean" to c.boolean, "variable" to c.variable, "tag" to c.tag,
    "attrName" to c.attrName, "attrValue" to c.attrValue, "fallback" to c.fallback,
)

fun allAppTextNamedSlots(t: AppTextColors): List<Pair<String, Color>> = listOf(
    "primary" to t.primary, "secondary" to t.secondary, "tertiary" to t.tertiary, "disabled" to t.disabled,
    "link" to t.link, "danger" to t.danger, "success" to t.success, "warning" to t.warning,
)

fun allFlowNamedSlots(f: BaseFlowColors): List<Pair<String, Color>> = listOf(
    "active" to f.active, "wait" to f.wait, "thinking" to f.thinking,
    "subagent" to f.subagent, "pinGlow" to f.pinGlow,
)

fun allInkNamedSlots(ink: ResolvedInkColors): List<Pair<String, InkFill>> = listOf(
    "heading" to ink.heading, "metric" to ink.metric,
    "assistant" to ink.assistant, "thinking" to ink.thinking,
)

fun assertColorSchemesEqualByValue(label: String, expected: ColorScheme, actual: ColorScheme) {
    assertEquals(48, ThemeColorSlot.entries.size)
    for (slot in ThemeColorSlot.entries) {
        assertEquals("$label ColorScheme.${slot.name}", slot.read(expected), slot.read(actual))
    }
}

fun SurfaceEngine.specForTest(slot: SurfaceSlot, hasGlassBackdrop: Boolean): SurfaceSpec {
    val pack = if (isGlass && hasGlassBackdrop) {
        resolved.compiledSurface.glassAllowedSlots
    } else {
        resolved.compiledSurface.opaqueFallbackSlots
    }
    return pack[slot]
}
