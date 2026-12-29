package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.ResolvedPackPalette
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.ShadowLayerSpec
import com.mine.mio.core.designsystem.theme.style.StrokeSpec
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleNavTransitions
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.floatTuning
import com.mine.mio.core.model.StyleTuningValue

internal const val DevBrutalistId = "dev_brutalist"
internal const val BrutalistKeyBorderWidthDp = "border_width_dp"
internal const val BrutalistKeyShadowOffsetDp = "shadow_offset_dp"
internal const val DefaultBrutalistBorderWidthDp = 2.0f
internal const val DefaultBrutalistShadowOffsetDp = 4.0f
internal const val MinBrutalistBorderWidthDp = 1.0f
internal const val MaxBrutalistBorderWidthDp = 4.0f
internal const val MinBrutalistShadowOffsetDp = 0.0f
internal const val MaxBrutalistShadowOffsetDp = 8.0f
private const val BorderWidthStepDp = 0.5f
private const val ShadowOffsetStepDp = 1.0f

private val ZeroCornerDp = 0.dp
private val BrutalistGroupItemSpacingDp = 8.dp
private val BrutalistHairlineDp = 2.dp
private val BrutalistStrongBorderDp = 3.dp
private val BrutalistPressOffsetDp = 3.dp

internal val BrutalistYellow = Color(0xFFFFE600)
internal val BrutalistFailedBg = Color(0xFFC40000)
private val BrutalistYellowDim = Color(0xFFE6CE00)
private val BrutalistCreamBg = Color(0xFFFFF8D6)
private val BrutalistLightSurfaceLow = Color(0xFFFFFBE6)
private val BrutalistLightSurfaceHigh = Color(0xFFFFF199)
private val BrutalistLightVariant = Color(0xFFF3F0DC)
private val BrutalistLightSecondaryText = Color(0xFF1A1A1A)
private val BrutalistLightError = Color(0xFFC40000)
private val BrutalistLightErrorContainer = Color(0xFFFFD6D6)
private val BrutalistLightSuccess = Color(0xFF006B1D)
private val BrutalistAccentRed = Color(0xFFC42B00)

private val BrutalistDarkBg = Color(0xFF0E0E0E)
private val BrutalistDarkSurface = Color(0xFF161616)
private val BrutalistDarkSurfaceHigh = Color(0xFF222222)
private val BrutalistDarkSurfaceHighest = Color(0xFF302D00)
private val BrutalistDarkVariant = Color(0xFF1F1F1F)
private val BrutalistDarkSecondaryText = Color(0xFFE6E6E6)
private val BrutalistDarkError = Color(0xFFFF6B6B)
private val BrutalistDarkErrorContainer = Color(0xFF5A0000)
private val BrutalistDarkSuccess = Color(0xFF4ADE80)
private val BrutalistDarkDimAccent = Color(0xFF2B2B2B)

// High-contrast Brutalist syntax highlight tokens (>= 5.4:1 against CodeBlock surfaceVariant in both modes)
private val BrutalistLightCodeKeyword = Color(0xFFC40000)
private val BrutalistLightCodeString = Color(0xFF005C1A)
private val BrutalistLightCodeNumber = Color(0xFF0033CC)
private val BrutalistLightCodeComment = Color(0xFF555246)
private val BrutalistLightCodeFunction = Color(0xFF002699)
private val BrutalistLightCodeOperator = Color(0xFF8A1C00)
private val BrutalistLightCodePunctuation = Color(0xFF1A1A1A)
private val BrutalistLightCodeClassName = Color(0xFF6B00A8)
private val BrutalistLightCodeProperty = Color(0xFF9E1F00)
private val BrutalistLightCodeBoolean = Color(0xFF7A3E00)
private val BrutalistLightCodeVariable = Color(0xFF111111)
private val BrutalistLightCodeTag = Color(0xFFB30000)
private val BrutalistLightCodeAttrName = Color(0xFF5C3D00)
private val BrutalistLightCodeAttrValue = Color(0xFF005238)

private val BrutalistDarkCodeNumber = Color(0xFF38BDF8)
private val BrutalistDarkCodeComment = Color(0xFFA8A89A)
private val BrutalistDarkCodeFunction = Color(0xFF60D5FF)
private val BrutalistDarkCodeOperator = Color(0xFFFF8A4C)
private val BrutalistDarkCodeClassName = Color(0xFFFFF066)
private val BrutalistDarkCodeBoolean = Color(0xFFF472B6)
private val BrutalistDarkCodeTag = Color(0xFFFF5E5B)
private val BrutalistDarkCodeAttrName = Color(0xFFFACC15)
private val BrutalistDarkCodeAttrValue = Color(0xFF86EFAC)

private fun buildBrutalistCodeHighlightColors(isDark: Boolean, bodyText: Color): CodeHighlightColors =
    if (isDark) {
        CodeHighlightColors(
            keyword = BrutalistYellow,
            string = BrutalistDarkSuccess,
            number = BrutalistDarkCodeNumber,
            comment = BrutalistDarkCodeComment,
            function = BrutalistDarkCodeFunction,
            operator = BrutalistDarkCodeOperator,
            punctuation = BrutalistDarkSecondaryText,
            className = BrutalistDarkCodeClassName,
            property = BrutalistDarkError,
            boolean = BrutalistDarkCodeBoolean,
            variable = Color.White,
            tag = BrutalistDarkCodeTag,
            attrName = BrutalistDarkCodeAttrName,
            attrValue = BrutalistDarkCodeAttrValue,
            fallback = bodyText,
        )
    } else {
        CodeHighlightColors(
            keyword = BrutalistLightCodeKeyword,
            string = BrutalistLightCodeString,
            number = BrutalistLightCodeNumber,
            comment = BrutalistLightCodeComment,
            function = BrutalistLightCodeFunction,
            operator = BrutalistLightCodeOperator,
            punctuation = BrutalistLightCodePunctuation,
            className = BrutalistLightCodeClassName,
            property = BrutalistLightCodeProperty,
            boolean = BrutalistLightCodeBoolean,
            variable = BrutalistLightCodeVariable,
            tag = BrutalistLightCodeTag,
            attrName = BrutalistLightCodeAttrName,
            attrValue = BrutalistLightCodeAttrValue,
            fallback = bodyText,
        )
    }

internal object BrutalistColorKeys {
    const val BORDER = "brutalist.border"
    const val SHADOW = "brutalist.shadow"
    const val ACCENT = "brutalist.accent"
    const val BADGE_CONTENT = "brutalist.badgeContent"
}

val DevBrutalistTuningSchema: StyleTuningSchema = StyleTuningSchema(
    listOf(
        StyleTuningParam.FloatRange(
            key = BrutalistKeyBorderWidthDp,
            label = "硬描边宽度",
            description = "调节新粗野主义纯硬边框线宽",
            min = MinBrutalistBorderWidthDp,
            max = MaxBrutalistBorderWidthDp,
            step = BorderWidthStepDp,
            defaultValue = DefaultBrutalistBorderWidthDp,
            unit = "dp",
        ),
        StyleTuningParam.FloatRange(
            key = BrutalistKeyShadowOffsetDp,
            label = "硬阴影偏移",
            description = "调节 0 模糊纯色硬偏移投影位移",
            min = MinBrutalistShadowOffsetDp,
            max = MaxBrutalistShadowOffsetDp,
            step = ShadowOffsetStepDp,
            defaultValue = DefaultBrutalistShadowOffsetDp,
            unit = "dp",
        ),
    ),
)

private val DevBrutalistShapes = StyleShapeTokens.fromGeometry(
    xsCorner = ZeroCornerDp,
    smallCorner = ZeroCornerDp,
    mediumCorner = ZeroCornerDp,
    largeCorner = ZeroCornerDp,
    groupOuterCorner = ZeroCornerDp,
    groupInnerCorner = ZeroCornerDp,
    groupItemSpacing = BrutalistGroupItemSpacingDp,
    bubbleTailCorner = ZeroCornerDp,
)

private val DevBrutalistTokens = StylePackTokens(
    shapes = DevBrutalistShapes,
    borders = MioStyleBorders(
        hairline = BrutalistHairlineDp,
        strong = BrutalistStrongBorderDp,
    ),
    typography = StyleTypographyTokens(
        fontFamily = JetBrainsMono,
        codeFontFamily = JetBrainsMono,
        useExpressiveTypography = false,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Stepped,
        pressFeedback = PressFeedback.HardOffset(dx = BrutalistPressOffsetDp, dy = BrutalistPressOffsetDp),
        colorTransitionMs = DefaultColorTransitionMs,
        navTransitions = StyleNavTransitions.Standard,
    ),
)

internal fun transformBrutalistPalette(
    baseScheme: ColorScheme,
    extendColors: ExtendColors,
    isDark: Boolean,
    @Suppress("UNUSED_PARAMETER") tuning: Map<String, StyleTuningValue>,
): ResolvedPackPalette {
    val scheme = if (isDark) {
        baseScheme.copy(
            primary = BrutalistYellow,
            onPrimary = Color.Black,
            primaryContainer = BrutalistYellow,
            onPrimaryContainer = Color.Black,
            inversePrimary = Color.Black,
            secondary = Color.White,
            onSecondary = Color.Black,
            secondaryContainer = BrutalistDarkSurfaceHighest,
            onSecondaryContainer = BrutalistYellow,
            tertiary = BrutalistAccentRed,
            onTertiary = Color.White,
            tertiaryContainer = BrutalistYellow,
            onTertiaryContainer = Color.Black,
            background = BrutalistDarkBg,
            onBackground = Color.White,
            surface = BrutalistDarkSurface,
            onSurface = Color.White,
            surfaceVariant = BrutalistDarkVariant,
            onSurfaceVariant = BrutalistDarkSecondaryText,
            surfaceTint = BrutalistYellow,
            inverseSurface = BrutalistYellow,
            inverseOnSurface = Color.Black,
            error = BrutalistDarkError,
            onError = Color.Black,
            errorContainer = BrutalistDarkErrorContainer,
            onErrorContainer = Color.White,
            outline = BrutalistYellow,
            outlineVariant = Color.White,
            scrim = Color.Black,
            surfaceBright = BrutalistDarkSurfaceHigh,
            surfaceDim = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = BrutalistDarkSurface,
            surfaceContainer = BrutalistDarkSurface,
            surfaceContainerHigh = BrutalistDarkSurfaceHigh,
            surfaceContainerHighest = BrutalistDarkSurfaceHighest,
            primaryFixed = BrutalistYellow,
            primaryFixedDim = BrutalistYellowDim,
            onPrimaryFixed = Color.Black,
            onPrimaryFixedVariant = BrutalistLightSecondaryText,
            secondaryFixed = BrutalistLightSurfaceHigh,
            secondaryFixedDim = BrutalistYellowDim,
            onSecondaryFixed = Color.Black,
            onSecondaryFixedVariant = BrutalistLightSecondaryText,
            tertiaryFixed = BrutalistDarkDimAccent,
            tertiaryFixedDim = BrutalistDarkSurfaceHigh,
            onTertiaryFixed = Color.White,
            onTertiaryFixedVariant = BrutalistDarkSecondaryText,
        )
    } else {
        baseScheme.copy(
            primary = Color.Black,
            onPrimary = BrutalistYellow,
            primaryContainer = BrutalistYellow,
            onPrimaryContainer = Color.Black,
            inversePrimary = BrutalistYellow,
            secondary = Color.Black,
            onSecondary = BrutalistYellow,
            secondaryContainer = BrutalistLightSurfaceHigh,
            onSecondaryContainer = Color.Black,
            tertiary = BrutalistAccentRed,
            onTertiary = Color.White,
            tertiaryContainer = BrutalistYellow,
            onTertiaryContainer = Color.Black,
            background = BrutalistCreamBg,
            onBackground = Color.Black,
            surface = Color.White,
            onSurface = Color.Black,
            surfaceVariant = BrutalistLightVariant,
            onSurfaceVariant = BrutalistLightSecondaryText,
            surfaceTint = Color.Black,
            inverseSurface = Color.Black,
            inverseOnSurface = BrutalistYellow,
            error = BrutalistLightError,
            onError = Color.White,
            errorContainer = BrutalistLightErrorContainer,
            onErrorContainer = Color.Black,
            outline = Color.Black,
            outlineVariant = Color.Black,
            scrim = Color.Black,
            surfaceBright = Color.White,
            surfaceDim = BrutalistLightVariant,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = BrutalistLightSurfaceLow,
            surfaceContainer = Color.White,
            surfaceContainerHigh = BrutalistLightSurfaceHigh,
            surfaceContainerHighest = BrutalistYellow,
            primaryFixed = BrutalistYellow,
            primaryFixedDim = BrutalistYellowDim,
            onPrimaryFixed = Color.Black,
            onPrimaryFixedVariant = BrutalistLightSecondaryText,
            secondaryFixed = BrutalistLightSurfaceHigh,
            secondaryFixedDim = BrutalistYellowDim,
            onSecondaryFixed = Color.Black,
            onSecondaryFixedVariant = BrutalistLightSecondaryText,
            tertiaryFixed = BrutalistLightErrorContainer,
            tertiaryFixedDim = BrutalistLightVariant,
            onTertiaryFixed = Color.Black,
            onTertiaryFixedVariant = BrutalistLightSecondaryText,
        )
    }
    val adjustedExtend = if (isDark) {
        extendColors.copy(
            green7 = BrutalistDarkSuccess,
            green9 = BrutalistDarkSuccess,
            red6 = BrutalistDarkError,
            red8 = BrutalistDarkError,
        )
    } else {
        extendColors.copy(
            green7 = BrutalistLightSuccess,
            green9 = BrutalistLightSuccess,
            red6 = BrutalistLightError,
            red8 = BrutalistLightError,
        )
    }
    val named = mapOf(
        BrutalistColorKeys.BORDER to if (isDark) BrutalistYellow else Color.Black,
        BrutalistColorKeys.SHADOW to if (isDark) BrutalistYellow else Color.Black,
        BrutalistColorKeys.ACCENT to BrutalistYellow,
        BrutalistColorKeys.BADGE_CONTENT to if (isDark) scheme.onSecondaryContainer else scheme.onPrimaryContainer,
    )
    return ResolvedPackPalette(
        colorScheme = scheme,
        extendColors = adjustedExtend,
        namedColors = named,
        codeHighlightColors = buildBrutalistCodeHighlightColors(isDark, scheme.onSurface),
    )
}

internal fun compileBrutalistSurfaces(
    @Suppress("UNUSED_PARAMETER") palette: ResolvedPackPalette,
    isDark: Boolean,
    tuning: Map<String, StyleTuningValue>,
    @Suppress("UNUSED_PARAMETER") allowGlass: Boolean,
): CompiledSurfacePack {
    val borderWidth = tuning
        .floatTuning(BrutalistKeyBorderWidthDp, DefaultBrutalistBorderWidthDp)
        .coerceIn(MinBrutalistBorderWidthDp, MaxBrutalistBorderWidthDp)
    val shadowOffset = tuning
        .floatTuning(BrutalistKeyShadowOffsetDp, DefaultBrutalistShadowOffsetDp)
        .coerceIn(MinBrutalistShadowOffsetDp, MaxBrutalistShadowOffsetDp)

    val borderSpec = StrokeSpec(
        widthDp = borderWidth,
        color = ColorSpec.Named(BrutalistColorKeys.BORDER),
        alpha = 1f,
    )
    val hardShadow: List<ShadowLayerSpec> = if (shadowOffset > 0f) {
        listOf(
            ShadowLayerSpec(
                radiusDp = 0f,
                spreadDp = 0f,
                offsetXDp = shadowOffset,
                offsetYDp = shadowOffset,
                color = ColorSpec.Named(BrutalistColorKeys.SHADOW),
                alpha = 1f,
            ),
        )
    } else {
        emptyList()
    }

    fun raisedSlot(colorSlot: SchemeColorSlot): SurfaceSpec = SurfaceSpec(
        fill = FillSpec.Solid(ColorSpec.Scheme(colorSlot)),
        stroke = borderSpec,
        outerShadows = hardShadow,
    )

    fun flatSlot(colorSlot: SchemeColorSlot): SurfaceSpec = SurfaceSpec(
        fill = FillSpec.Solid(ColorSpec.Scheme(colorSlot)),
        stroke = borderSpec,
    )

    val cardSelectedSlot = if (isDark) SchemeColorSlot.SecondaryContainer else SchemeColorSlot.PrimaryContainer
    val slots = SurfaceSpecPack(
        mapOf(
            SurfaceSlot.AssistantBubble to raisedSlot(SchemeColorSlot.Surface),
            SurfaceSlot.UserBubble to raisedSlot(SchemeColorSlot.PrimaryContainer),
            SurfaceSlot.Composer to raisedSlot(SchemeColorSlot.Surface),
            SurfaceSlot.Thinking to flatSlot(SchemeColorSlot.SurfaceVariant),
            SurfaceSlot.Summary to flatSlot(SchemeColorSlot.SurfaceContainerHigh),
            SurfaceSlot.CodeBlock to flatSlot(SchemeColorSlot.SurfaceVariant),
            SurfaceSlot.Details to flatSlot(SchemeColorSlot.SurfaceContainerLow),
            SurfaceSlot.ImageBlock to raisedSlot(SchemeColorSlot.Surface),
            SurfaceSlot.SnackbarSuccess to raisedSlot(SchemeColorSlot.Surface),
            SurfaceSlot.SnackbarError to raisedSlot(SchemeColorSlot.SurfaceContainerLow),
            SurfaceSlot.BottomBar to raisedSlot(SchemeColorSlot.Surface),
            SurfaceSlot.FoldedBox to flatSlot(SchemeColorSlot.SurfaceVariant),
            SurfaceSlot.FoldedBoxDialog to raisedSlot(SchemeColorSlot.Surface),
            SurfaceSlot.Pill to raisedSlot(cardSelectedSlot),
            SurfaceSlot.Card to raisedSlot(SchemeColorSlot.Surface),
            SurfaceSlot.CardSelected to raisedSlot(cardSelectedSlot),
            SurfaceSlot.ControlRaised to raisedSlot(SchemeColorSlot.Surface),
            SurfaceSlot.ControlInset to flatSlot(SchemeColorSlot.SurfaceVariant),
            SurfaceSlot.DialogSurface to raisedSlot(SchemeColorSlot.Surface),
            SurfaceSlot.DialogInset to flatSlot(SchemeColorSlot.SurfaceVariant),
            SurfaceSlot.Badge to flatSlot(cardSelectedSlot),
        ),
    )

    return CompiledSurfacePack(
        glassAllowedSlots = slots,
        opaqueFallbackSlots = slots,
        semantics = CompiledSurfaceSemantics(
            supportsGlass = false,
            usesChromaticNavLens = false,
            pageCanvasColor = ColorSpec.Scheme(SchemeColorSlot.Background),
            cardContainerColor = ColorSpec.Scheme(SchemeColorSlot.Surface),
            insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceVariant),
            dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.Surface),
            dividerColor = ColorSpec.Named(BrutalistColorKeys.BORDER),
            badgeContentColor = ColorSpec.Named(BrutalistColorKeys.BADGE_CONTENT),
            userBubbleNeutralOnSurface = false,
        ),
    )
}

/**
 * 开发态极端试金石 1（仅 Debug 编入）：新粗野主义（Neo-Brutalism）。
 * 0dp 绝对直角、可调纯硬描边、0-blur 硬偏移阴影、阶梯动效、等宽字体与文档流硬框聊天舞台。
 */
val DevBrutalistPack: StylePack = StylePack(
    id = DevBrutalistId,
    label = "Brutalist（试金石）",
    description = "0dp 绝对直角、纯黑硬描边、0 模糊硬偏移阴影与文档流等宽视觉（仅 Debug）",
    tuningSchema = DevBrutalistTuningSchema,
    suspensions = PreferenceSuspensions(
        suspendWallpaper = true,
        suspendAvatarSurge = true,
        suspendScrollBounce = true,
        suspendMessageBubble = true,
    ),
    tokens = DevBrutalistTokens,
    chromeBlurTarget = ChromeBlurTarget.None,
    controlRenderer = DevBrutalistControlRenderer,
    chromeRenderer = DevBrutalistPageChromeRenderer,
    chatStageRenderer = DevBrutalistChatStageRenderer,
    paletteTransform = ::transformBrutalistPalette,
    surfaceCompiler = ::compileBrutalistSurfaces,
    previewCard = { palette, isDark -> DevBrutalistPreviewCard(palette, isDark) },
    isDebugOnly = true,
)
