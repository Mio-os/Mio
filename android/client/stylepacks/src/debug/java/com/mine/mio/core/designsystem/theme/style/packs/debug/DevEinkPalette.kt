package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.BaseFlowColors
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.buildSolidInkSlots
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.StrokeSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.boolTuning
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.StyleTuningValue

private const val EinkBorderWidthDp = 1.0f
private const val EinkReadOnlyBorderAlpha = 0.6f

// Light grayscale ink & paper constants (strict R == G == B)
private val EinkLightBoostPrimaryContainer = Color(0xFFE0E0E0)
private val EinkLightNormalPrimaryContainer = Color(0xFFEEEEEE)
private val EinkLightBoostSecondary = Color(0xFF1A1A1A)
private val EinkLightNormalSecondary = Color(0xFF424242)
private val EinkLightBoostSecondaryContainer = Color(0xFFE6E6E6)
private val EinkLightNormalSecondaryContainer = Color(0xFFF2F2F2)
private val EinkLightBoostTertiary = Color(0xFF262626)
private val EinkLightNormalTertiary = Color(0xFF555555)
private val EinkLightBoostTertiaryContainer = Color(0xFFDDDDDD)
private val EinkLightNormalTertiaryContainer = Color(0xFFECECEC)
private val EinkLightBoostVariant = Color(0xFFEAEAEA)
private val EinkLightNormalVariant = Color(0xFFF4F4F4)
private val EinkLightBoostOnVariant = Color(0xFF111111)
private val EinkLightNormalOnVariant = Color(0xFF595959)
private val EinkLightNormalOutline = Color(0xFF666666)
private val EinkLightBoostOutlineVariant = Color(0xFF222222)
private val EinkLightNormalOutlineVariant = Color(0xFF999999)
private val EinkLightDim = Color(0xFFEDEDED)
private val EinkLightContainerLow = Color(0xFFFAFAFA)
private val EinkLightContainer = Color(0xFFF5F5F5)
private val EinkLightContainerHigh = Color(0xFFEEEEEE)
private val EinkLightContainerHighest = Color(0xFFE5E5E5)

// Dark grayscale ink & paper constants (strict R == G == B)
private val EinkDarkBoostPrimaryContainer = Color(0xFF262626)
private val EinkDarkNormalPrimaryContainer = Color(0xFF1A1A1A)
private val EinkDarkBoostSecondary = Color(0xFFE5E5E5)
private val EinkDarkNormalSecondary = Color(0xFFBDBDBD)
private val EinkDarkBoostSecondaryContainer = Color(0xFF222222)
private val EinkDarkNormalSecondaryContainer = Color(0xFF181818)
private val EinkDarkBoostTertiary = Color(0xFFD9D9D9)
private val EinkDarkNormalTertiary = Color(0xFFA8A8A8)
private val EinkDarkBoostTertiaryContainer = Color(0xFF292929)
private val EinkDarkNormalTertiaryContainer = Color(0xFF1C1C1C)
private val EinkDarkBoostVariant = Color(0xFF1A1A1A)
private val EinkDarkNormalVariant = Color(0xFF121212)
private val EinkDarkBoostOnVariant = Color(0xFFEEEEEE)
private val EinkDarkNormalOnVariant = Color(0xFFA6A6A6)
private val EinkDarkNormalOutline = Color(0xFF999999)
private val EinkDarkBoostOutlineVariant = Color(0xFFDDDDDD)
private val EinkDarkNormalOutlineVariant = Color(0xFF666666)
private val EinkDarkBright = Color(0xFF121212)
private val EinkDarkContainerLow = Color(0xFF0A0A0A)
private val EinkDarkContainer = Color(0xFF121212)
private val EinkDarkContainerHigh = Color(0xFF1A1A1A)
private val EinkDarkContainerHighest = Color(0xFF242424)
private val EinkDarkErrorContainer = Color(0xFF2B2B2B)

internal object EinkColorKeys {
    const val BORDER = "eink.border"
    const val BADGE_CONTENT = "eink.badgeContent"
}

private fun einkGray(level: Int): Color = Color(level, level, level)

// 严格确定性 68 槽纯灰阶浅色扩展色板（ColorPolicy.Locked：全槽 R == G == B，零输入色源依赖）
private val EinkLightExtendColors: ExtendColors = ExtendColors(
    red1 = einkGray(240), red2 = einkGray(218), red3 = einkGray(192),
    red4 = einkGray(162), red5 = einkGray(134), red6 = Color.Black,
    red7 = einkGray(74), red8 = Color.Black, red9 = einkGray(32),
    red10 = einkGray(16),
    orange1 = einkGray(245), orange2 = einkGray(226), orange3 = einkGray(204),
    orange4 = einkGray(178), orange5 = einkGray(152), orange6 = einkGray(126),
    orange7 = einkGray(96), orange8 = einkGray(68), orange9 = einkGray(44),
    orange10 = einkGray(22),
    green1 = einkGray(242), green2 = einkGray(216), green3 = einkGray(188),
    green4 = einkGray(160), green5 = einkGray(130), green6 = einkGray(102),
    green7 = Color.Black, green8 = einkGray(64), green9 = Color.Black,
    green10 = einkGray(20),
    blue1 = einkGray(244), blue2 = einkGray(222), blue3 = einkGray(196),
    blue4 = einkGray(168), blue5 = einkGray(140), blue6 = einkGray(112),
    blue7 = einkGray(84), blue8 = einkGray(58), blue9 = einkGray(36),
    blue10 = einkGray(18),
    gray1 = einkGray(247), gray2 = einkGray(242), gray3 = einkGray(229),
    gray4 = einkGray(204), gray5 = einkGray(172), gray6 = einkGray(140),
    gray7 = einkGray(112), gray8 = einkGray(82), gray9 = einkGray(42),
    gray10 = einkGray(28),
    onScrim = Color.White,
    meshBase = Color.White, meshBlob1 = einkGray(238),
    meshBlob2 = einkGray(224), meshBlob3 = einkGray(210),
    pillGlowBlue = einkGray(112), pillGlowRed = einkGray(88),
    pillGlowYellow = einkGray(184), pillGlowGreen = einkGray(136),
    comfyModel = einkGray(150), comfyClip = einkGray(168), comfyVae = einkGray(138),
    comfyConditioning = einkGray(156), comfyLatent = einkGray(144), comfyImage = einkGray(132),
    comfyMask = einkGray(160), comfyVideo = einkGray(148), comfyFallback = einkGray(128),
)

// 严格确定性 68 槽纯灰阶深色扩展色板（ColorPolicy.Locked：全槽 R == G == B，零输入色源依赖）
private val EinkDarkExtendColors: ExtendColors = ExtendColors(
    red1 = einkGray(18), red2 = einkGray(36), red3 = einkGray(58),
    red4 = einkGray(84), red5 = einkGray(114), red6 = Color.White,
    red7 = einkGray(172), red8 = Color.White, red9 = einkGray(218),
    red10 = einkGray(242),
    orange1 = einkGray(22), orange2 = einkGray(44), orange3 = einkGray(68),
    orange4 = einkGray(96), orange5 = einkGray(126), orange6 = einkGray(152),
    orange7 = einkGray(178), orange8 = einkGray(204), orange9 = einkGray(226),
    orange10 = einkGray(246),
    green1 = einkGray(20), green2 = einkGray(42), green3 = einkGray(66),
    green4 = einkGray(92), green5 = einkGray(120), green6 = einkGray(148),
    green7 = Color.White, green8 = einkGray(196), green9 = Color.White,
    green10 = einkGray(242),
    blue1 = einkGray(18), blue2 = einkGray(38), blue3 = einkGray(62),
    blue4 = einkGray(88), blue5 = einkGray(118), blue6 = einkGray(146),
    blue7 = einkGray(174), blue8 = einkGray(202), blue9 = einkGray(224),
    blue10 = einkGray(244),
    gray1 = einkGray(24), gray2 = einkGray(46), gray3 = einkGray(72),
    gray4 = einkGray(96), gray5 = einkGray(122), gray6 = einkGray(146),
    gray7 = einkGray(172), gray8 = einkGray(198), gray9 = einkGray(224),
    gray10 = einkGray(246),
    onScrim = Color.White,
    meshBase = Color.Black, meshBlob1 = einkGray(28),
    meshBlob2 = einkGray(42), meshBlob3 = einkGray(56),
    pillGlowBlue = einkGray(146), pillGlowRed = einkGray(168),
    pillGlowYellow = einkGray(204), pillGlowGreen = einkGray(182),
    comfyModel = einkGray(156), comfyClip = einkGray(174), comfyVae = einkGray(144),
    comfyConditioning = einkGray(162), comfyLatent = einkGray(150), comfyImage = einkGray(138),
    comfyMask = einkGray(168), comfyVideo = einkGray(154), comfyFallback = einkGray(132),
)

// Pure grayscale syntax highlight tokens (strict R == G == B, >= 5.2:1 contrast against CodeBlock bg)
private val EinkLightCodeKeyword = Color(0xFF000000)
private val EinkLightCodeString = Color(0xFF333333)
private val EinkLightCodeNumber = Color(0xFF262626)
private val EinkLightCodeComment = Color(0xFF666666)
private val EinkLightCodeFunction = Color(0xFF141414)
private val EinkLightCodeOperator = Color(0xFF3D3D3D)
private val EinkLightCodePunctuation = Color(0xFF4D4D4D)
private val EinkLightCodeClassName = Color(0xFF1A1A1A)
private val EinkLightCodeProperty = Color(0xFF2E2E2E)
private val EinkLightCodeBoolean = Color(0xFF222222)
private val EinkLightCodeVariable = Color(0xFF2B2B2B)
private val EinkLightCodeTag = Color(0xFF1F1F1F)
private val EinkLightCodeAttrName = Color(0xFF383838)
private val EinkLightCodeAttrValue = Color(0xFF454545)

private val EinkDarkCodeKeyword = Color(0xFFFFFFFF)
private val EinkDarkCodeString = Color(0xFFCCCCCC)
private val EinkDarkCodeNumber = Color(0xFFD9D9D9)
private val EinkDarkCodeComment = Color(0xFF999999)
private val EinkDarkCodeFunction = Color(0xFFEBEBEB)
private val EinkDarkCodeOperator = Color(0xFFC2C2C2)
private val EinkDarkCodePunctuation = Color(0xFFB3B3B3)
private val EinkDarkCodeClassName = Color(0xFFE5E5E5)
private val EinkDarkCodeProperty = Color(0xFFD1D1D1)
private val EinkDarkCodeBoolean = Color(0xFFDDDDDD)
private val EinkDarkCodeVariable = Color(0xFFD4D4D4)
private val EinkDarkCodeTag = Color(0xFFE0E0E0)
private val EinkDarkCodeAttrName = Color(0xFFC7C7C7)
private val EinkDarkCodeAttrValue = Color(0xFFBABABA)

private fun buildEinkCodeHighlightColors(isDark: Boolean, bodyText: Color): CodeHighlightColors =
    if (isDark) {
        CodeHighlightColors(
            keyword = EinkDarkCodeKeyword,
            string = EinkDarkCodeString,
            number = EinkDarkCodeNumber,
            comment = EinkDarkCodeComment,
            function = EinkDarkCodeFunction,
            operator = EinkDarkCodeOperator,
            punctuation = EinkDarkCodePunctuation,
            className = EinkDarkCodeClassName,
            property = EinkDarkCodeProperty,
            boolean = EinkDarkCodeBoolean,
            variable = EinkDarkCodeVariable,
            tag = EinkDarkCodeTag,
            attrName = EinkDarkCodeAttrName,
            attrValue = EinkDarkCodeAttrValue,
            fallback = bodyText,
        )
    } else {
        CodeHighlightColors(
            keyword = EinkLightCodeKeyword,
            string = EinkLightCodeString,
            number = EinkLightCodeNumber,
            comment = EinkLightCodeComment,
            function = EinkLightCodeFunction,
            operator = EinkLightCodeOperator,
            punctuation = EinkLightCodePunctuation,
            className = EinkLightCodeClassName,
            property = EinkLightCodeProperty,
            boolean = EinkLightCodeBoolean,
            variable = EinkLightCodeVariable,
            tag = EinkLightCodeTag,
            attrName = EinkLightCodeAttrName,
            attrValue = EinkLightCodeAttrValue,
            fallback = bodyText,
        )
    }

private val EinkLightFlowColors = BaseFlowColors(
    active = Color.Black,
    wait = einkGray(74),
    thinking = einkGray(96),
    subagent = einkGray(44),
    pinGlow = Color.Black,
)

private val EinkDarkFlowColors = BaseFlowColors(
    active = Color.White,
    wait = einkGray(184),
    thinking = einkGray(162),
    subagent = einkGray(216),
    pinGlow = Color.White,
)

internal fun transformEinkPalette(
    baseInput: BaseColorInput,
    tuning: Map<String, StyleTuningValue>,
): ResolvedStyleColors {
    val isDark = baseInput.isDark
    val boost = tuning.boolTuning(EinkKeyContrastBoost, true)
    val scheme = if (isDark) buildDarkEinkScheme(boost) else buildLightEinkScheme(boost)
    val grayExtend = if (isDark) EinkDarkExtendColors else EinkLightExtendColors
    val resolvedText = textColors(scheme, grayExtend)
    val named = mapOf(
        EinkColorKeys.BORDER to scheme.outline,
        EinkColorKeys.BADGE_CONTENT to scheme.onPrimaryContainer,
    )
    return ResolvedStyleColors(
        colorScheme = scheme,
        textColors = resolvedText,
        extendColors = grayExtend,
        codeHighlightColors = buildEinkCodeHighlightColors(isDark, scheme.onSurface),
        flow = if (isDark) EinkDarkFlowColors else EinkLightFlowColors,
        ink = buildSolidInkSlots(primaryColor = resolvedText.primary, mutedColor = resolvedText.secondary),
        namedColors = named,
    )
}

private fun buildDarkEinkScheme(boost: Boolean): ColorScheme {
    val secondary = if (boost) EinkDarkBoostSecondary else EinkDarkNormalSecondary
    val tertiary = if (boost) EinkDarkBoostTertiary else EinkDarkNormalTertiary
    return darkColorScheme(
        primary = Color.White,
        onPrimary = Color.Black,
        primaryContainer = if (boost) EinkDarkBoostPrimaryContainer else EinkDarkNormalPrimaryContainer,
        onPrimaryContainer = Color.White,
        inversePrimary = Color.Black,
        secondary = secondary,
        onSecondary = Color.Black,
        secondaryContainer = if (boost) EinkDarkBoostSecondaryContainer else EinkDarkNormalSecondaryContainer,
        onSecondaryContainer = Color.White,
        tertiary = tertiary,
        onTertiary = Color.Black,
        tertiaryContainer = if (boost) EinkDarkBoostTertiaryContainer else EinkDarkNormalTertiaryContainer,
        onTertiaryContainer = Color.White,
        background = Color.Black,
        onBackground = Color.White,
        surface = Color.Black,
        onSurface = Color.White,
        surfaceVariant = if (boost) EinkDarkBoostVariant else EinkDarkNormalVariant,
        onSurfaceVariant = if (boost) EinkDarkBoostOnVariant else EinkDarkNormalOnVariant,
        surfaceTint = Color.White,
        inverseSurface = Color.White,
        inverseOnSurface = Color.Black,
        error = Color.White,
        onError = Color.Black,
        errorContainer = EinkDarkErrorContainer,
        onErrorContainer = Color.White,
        outline = if (boost) Color.White else EinkDarkNormalOutline,
        outlineVariant = if (boost) EinkDarkBoostOutlineVariant else EinkDarkNormalOutlineVariant,
        scrim = Color.Black,
        surfaceBright = EinkDarkBright,
        surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = EinkDarkContainerLow,
        surfaceContainer = EinkDarkContainer,
        surfaceContainerHigh = EinkDarkContainerHigh,
        surfaceContainerHighest = EinkDarkContainerHighest,
        primaryFixed = Color.White,
        primaryFixedDim = secondary,
        onPrimaryFixed = Color.Black,
        onPrimaryFixedVariant = EinkDarkContainerHighest,
        secondaryFixed = secondary,
        secondaryFixedDim = tertiary,
        onSecondaryFixed = Color.Black,
        onSecondaryFixedVariant = EinkDarkContainerHighest,
        tertiaryFixed = tertiary,
        tertiaryFixedDim = EinkDarkNormalOnVariant,
        onTertiaryFixed = Color.Black,
        onTertiaryFixedVariant = EinkDarkContainerHighest,
    )
}

private fun buildLightEinkScheme(boost: Boolean): ColorScheme {
    val secondary = if (boost) EinkLightBoostSecondary else EinkLightNormalSecondary
    val tertiary = if (boost) EinkLightBoostTertiary else EinkLightNormalTertiary
    return lightColorScheme(
        primary = Color.Black,
        onPrimary = Color.White,
        primaryContainer = if (boost) EinkLightBoostPrimaryContainer else EinkLightNormalPrimaryContainer,
        onPrimaryContainer = Color.Black,
        inversePrimary = Color.White,
        secondary = secondary,
        onSecondary = Color.White,
        secondaryContainer = if (boost) EinkLightBoostSecondaryContainer else EinkLightNormalSecondaryContainer,
        onSecondaryContainer = Color.Black,
        tertiary = tertiary,
        onTertiary = Color.White,
        tertiaryContainer = if (boost) EinkLightBoostTertiaryContainer else EinkLightNormalTertiaryContainer,
        onTertiaryContainer = Color.Black,
        background = Color.White,
        onBackground = Color.Black,
        surface = Color.White,
        onSurface = Color.Black,
        surfaceVariant = if (boost) EinkLightBoostVariant else EinkLightNormalVariant,
        onSurfaceVariant = if (boost) EinkLightBoostOnVariant else EinkLightNormalOnVariant,
        surfaceTint = Color.Black,
        inverseSurface = Color.Black,
        inverseOnSurface = Color.White,
        error = Color.Black,
        onError = Color.White,
        errorContainer = EinkLightBoostPrimaryContainer,
        onErrorContainer = Color.Black,
        outline = if (boost) Color.Black else EinkLightNormalOutline,
        outlineVariant = if (boost) EinkLightBoostOutlineVariant else EinkLightNormalOutlineVariant,
        scrim = Color.Black,
        surfaceBright = Color.White,
        surfaceDim = EinkLightDim,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = EinkLightContainerLow,
        surfaceContainer = EinkLightContainer,
        surfaceContainerHigh = EinkLightContainerHigh,
        surfaceContainerHighest = EinkLightContainerHighest,
        primaryFixed = EinkLightContainerHighest,
        primaryFixedDim = EinkLightBoostPrimaryContainer,
        onPrimaryFixed = Color.Black,
        onPrimaryFixedVariant = EinkLightBoostOnVariant,
        secondaryFixed = EinkLightContainerHigh,
        secondaryFixedDim = EinkLightBoostSecondaryContainer,
        onSecondaryFixed = Color.Black,
        onSecondaryFixedVariant = EinkLightBoostOnVariant,
        tertiaryFixed = EinkLightContainer,
        tertiaryFixedDim = EinkLightBoostTertiaryContainer,
        onTertiaryFixed = Color.Black,
        onTertiaryFixedVariant = EinkLightBoostOnVariant,
    )
}

internal fun compileEinkSurfaces(
    @Suppress("UNUSED_PARAMETER") colors: ResolvedStyleColors,
    @Suppress("UNUSED_PARAMETER") isDark: Boolean,
    @Suppress("UNUSED_PARAMETER") tuning: Map<String, StyleTuningValue>,
    @Suppress("UNUSED_PARAMETER") allowGlass: Boolean,
): CompiledSurfacePack {
    val thinBorder = StrokeSpec(
        widthDp = EinkBorderWidthDp,
        color = ColorSpec.Named(EinkColorKeys.BORDER),
        alpha = 1f,
    )

    fun paperSlot(colorSlot: SchemeColorSlot = SchemeColorSlot.Surface): SurfaceSpec = SurfaceSpec(
        fill = FillSpec.Solid(ColorSpec.Scheme(colorSlot)),
        effects = emptyList(),
        stroke = thinBorder,
        elevationDp = 0f,
        outerShadows = emptyList(),
        innerShadows = emptyList(),
    )

    val slots = SurfaceSpecPack(
        mapOf(
            SurfaceSlot.AssistantBubble to paperSlot(SchemeColorSlot.Surface),
            SurfaceSlot.UserBubble to paperSlot(SchemeColorSlot.SurfaceContainerLow),
            SurfaceSlot.Composer to paperSlot(SchemeColorSlot.Surface),
            SurfaceSlot.Thinking to paperSlot(SchemeColorSlot.SurfaceContainerLow),
            SurfaceSlot.Summary to paperSlot(SchemeColorSlot.SurfaceContainerLow),
            SurfaceSlot.CodeBlock to paperSlot(SchemeColorSlot.SurfaceContainer),
            SurfaceSlot.Details to paperSlot(SchemeColorSlot.SurfaceContainerLow),
            SurfaceSlot.ImageBlock to paperSlot(SchemeColorSlot.Surface),
            SurfaceSlot.SnackbarSuccess to paperSlot(SchemeColorSlot.Surface),
            SurfaceSlot.SnackbarError to paperSlot(SchemeColorSlot.SurfaceContainerLow),
            SurfaceSlot.BottomBar to paperSlot(SchemeColorSlot.Surface),
            SurfaceSlot.FoldedBox to paperSlot(SchemeColorSlot.SurfaceContainerLow),
            SurfaceSlot.FoldedBoxDialog to paperSlot(SchemeColorSlot.Surface),
            SurfaceSlot.Pill to paperSlot(SchemeColorSlot.Surface),
            SurfaceSlot.Card to paperSlot(SchemeColorSlot.Surface),
            SurfaceSlot.CardSelected to paperSlot(SchemeColorSlot.PrimaryContainer),
            SurfaceSlot.ControlRaised to paperSlot(SchemeColorSlot.Surface),
            SurfaceSlot.ControlInset to paperSlot(SchemeColorSlot.SurfaceContainerLow),
            SurfaceSlot.DialogSurface to paperSlot(SchemeColorSlot.Surface),
            SurfaceSlot.DialogInset to paperSlot(SchemeColorSlot.SurfaceContainerLow),
            SurfaceSlot.Badge to paperSlot(SchemeColorSlot.PrimaryContainer),
        ),
    )

    return CompiledSurfacePack(
        glassAllowedSlots = slots,
        opaqueFallbackSlots = slots,
        semantics = CompiledSurfaceSemantics(
            supportsGlass = false,
            usesChromaticNavLens = false,
            staticBackdropBlurDp = 0f,
            pageCanvasColor = ColorSpec.Scheme(SchemeColorSlot.Background),
            cardContainerColor = ColorSpec.Scheme(SchemeColorSlot.Surface),
            insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow),
            dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.Surface),
            dividerColor = ColorSpec.Named(EinkColorKeys.BORDER),
            badgeContentColor = ColorSpec.Named(EinkColorKeys.BADGE_CONTENT),
            etchedDividerDark = ColorSpec.Named(EinkColorKeys.BORDER),
            etchedDividerLight = ColorSpec.Named(EinkColorKeys.BORDER),
            selectedCardContentColor = ColorSpec.Scheme(SchemeColorSlot.OnPrimaryContainer),
            fieldContainerColor = ColorSpec.Absolute(0x00000000L),
            fieldBorderColor = ColorSpec.Scheme(SchemeColorSlot.Outline),
            fieldFocusedBorderColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
            fieldReadOnlyBorderColor = ColorSpec.WithAlpha(
                ColorSpec.Scheme(SchemeColorSlot.Outline),
                EinkReadOnlyBorderAlpha,
            ),
            userBubbleNeutralOnSurface = true,
        ),
    )
}
