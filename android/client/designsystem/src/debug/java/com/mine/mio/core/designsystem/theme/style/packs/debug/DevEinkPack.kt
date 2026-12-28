package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleShapes
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.ResolvedPackPalette
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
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
import com.mine.mio.core.designsystem.theme.style.boolTuning
import com.mine.mio.core.designsystem.theme.style.perceptualLuma
import com.mine.mio.core.model.StyleTuningValue

internal const val DevEinkId = "dev_eink"
internal const val EinkKeyContrastBoost = "contrast_boost"
private const val EinkBorderWidthDp = 1.0f

private val EinkZeroCornerDp = 0.dp
private val EinkGroupSpacingDp = 4.dp
private val EinkHairlineDp = 1.dp
private val EinkStrongBorderDp = 2.dp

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
    const val INK = "eink.ink"
    const val PAPER = "eink.paper"
    const val BADGE_CONTENT = "eink.badgeContent"
}

val DevEinkTuningSchema: StyleTuningSchema = StyleTuningSchema(
    listOf(
        StyleTuningParam.BooleanToggle(
            key = EinkKeyContrastBoost,
            label = "高对比墨水增强",
            description = "拉高次级文本与 1dp 细线边框对比度，适合电子墨水阅读",
            defaultValue = true,
        ),
    ),
)

private val DevEinkShapes = MioStyleShapes(
    xsCorner = EinkZeroCornerDp,
    smallCorner = EinkZeroCornerDp,
    mediumCorner = EinkZeroCornerDp,
    largeCorner = EinkZeroCornerDp,
    groupOuterCorner = EinkZeroCornerDp,
    groupInnerCorner = EinkZeroCornerDp,
    groupItemSpacing = EinkGroupSpacingDp,
    bubbleTailCorner = EinkZeroCornerDp,
)

private val EinkZeroCornerShape = RoundedCornerShape(EinkZeroCornerDp)

private val DevEinkShapeTokens = StyleShapeTokens(
    container = RectangleShape,
    control = RectangleShape,
    pill = RectangleShape,
    avatar = RectangleShape,
    bubble = RectangleShape,
    overlay = RectangleShape,
    materialExtraSmall = EinkZeroCornerShape,
    materialSmall = EinkZeroCornerShape,
    materialMedium = EinkZeroCornerShape,
    materialLarge = EinkZeroCornerShape,
    materialExtraLarge = EinkZeroCornerShape,
    sliceShape = { _, _ -> RectangleShape },
)

private val DevEinkTokens = StylePackTokens(
    shapes = DevEinkShapeTokens,
    geometry = DevEinkShapes,
    borders = MioStyleBorders(
        hairline = EinkHairlineDp,
        strong = EinkStrongBorderDp,
    ),
    typography = StyleTypographyTokens(
        fontFamily = FontFamily.Serif,
        codeFontFamily = JetBrainsMono,
        useExpressiveTypography = false,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Instant,
        pressFeedback = PressFeedback.InvertFlash,
        colorTransitionMs = 0,
        navTransitions = StyleNavTransitions.Instant,
    ),
)

private fun Color.toPureGrayscale(): Color {
    val g = perceptualLuma(this).coerceIn(0f, 1f)
    return Color(red = g, green = g, blue = g, alpha = alpha)
}

private fun ExtendColors.toGrayscale(): ExtendColors = copy(
    red1 = red1.toPureGrayscale(), red2 = red2.toPureGrayscale(), red3 = red3.toPureGrayscale(), red4 = red4.toPureGrayscale(), red5 = red5.toPureGrayscale(),
    red6 = red6.toPureGrayscale(), red7 = red7.toPureGrayscale(), red8 = red8.toPureGrayscale(), red9 = red9.toPureGrayscale(), red10 = red10.toPureGrayscale(),
    orange1 = orange1.toPureGrayscale(), orange2 = orange2.toPureGrayscale(), orange3 = orange3.toPureGrayscale(), orange4 = orange4.toPureGrayscale(), orange5 = orange5.toPureGrayscale(),
    orange6 = orange6.toPureGrayscale(), orange7 = orange7.toPureGrayscale(), orange8 = orange8.toPureGrayscale(), orange9 = orange9.toPureGrayscale(), orange10 = orange10.toPureGrayscale(),
    green1 = green1.toPureGrayscale(), green2 = green2.toPureGrayscale(), green3 = green3.toPureGrayscale(), green4 = green4.toPureGrayscale(), green5 = green5.toPureGrayscale(),
    green6 = green6.toPureGrayscale(), green7 = green7.toPureGrayscale(), green8 = green8.toPureGrayscale(), green9 = green9.toPureGrayscale(), green10 = green10.toPureGrayscale(),
    blue1 = blue1.toPureGrayscale(), blue2 = blue2.toPureGrayscale(), blue3 = blue3.toPureGrayscale(), blue4 = blue4.toPureGrayscale(), blue5 = blue5.toPureGrayscale(),
    blue6 = blue6.toPureGrayscale(), blue7 = blue7.toPureGrayscale(), blue8 = blue8.toPureGrayscale(), blue9 = blue9.toPureGrayscale(), blue10 = blue10.toPureGrayscale(),
    meshBase = meshBase.toPureGrayscale(), meshBlob1 = meshBlob1.toPureGrayscale(), meshBlob2 = meshBlob2.toPureGrayscale(), meshBlob3 = meshBlob3.toPureGrayscale(),
    pillGlowBlue = pillGlowBlue.toPureGrayscale(), pillGlowRed = pillGlowRed.toPureGrayscale(), pillGlowYellow = pillGlowYellow.toPureGrayscale(), pillGlowGreen = pillGlowGreen.toPureGrayscale(),
    comfyModel = comfyModel.toPureGrayscale(), comfyClip = comfyClip.toPureGrayscale(), comfyVae = comfyVae.toPureGrayscale(), comfyConditioning = comfyConditioning.toPureGrayscale(),
    comfyLatent = comfyLatent.toPureGrayscale(), comfyImage = comfyImage.toPureGrayscale(), comfyMask = comfyMask.toPureGrayscale(), comfyVideo = comfyVideo.toPureGrayscale(), comfyFallback = comfyFallback.toPureGrayscale(),
)

internal fun transformEinkPalette(
    baseScheme: ColorScheme,
    extendColors: ExtendColors,
    isDark: Boolean,
    tuning: Map<String, StyleTuningValue>,
): ResolvedPackPalette {
    val boost = tuning.boolTuning(EinkKeyContrastBoost, true)
    val scheme = if (isDark) {
        val secondary = if (boost) EinkDarkBoostSecondary else EinkDarkNormalSecondary
        val primaryContainer = if (boost) EinkDarkBoostPrimaryContainer else EinkDarkNormalPrimaryContainer
        val secondaryContainer = if (boost) EinkDarkBoostSecondaryContainer else EinkDarkNormalSecondaryContainer
        val tertiary = if (boost) EinkDarkBoostTertiary else EinkDarkNormalTertiary
        val tertiaryContainer = if (boost) EinkDarkBoostTertiaryContainer else EinkDarkNormalTertiaryContainer
        val outline = if (boost) Color.White else EinkDarkNormalOutline
        baseScheme.copy(
            primary = Color.White,
            onPrimary = Color.Black,
            primaryContainer = primaryContainer,
            onPrimaryContainer = Color.White,
            inversePrimary = Color.Black,
            secondary = secondary,
            onSecondary = Color.Black,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = Color.White,
            tertiary = tertiary,
            onTertiary = Color.Black,
            tertiaryContainer = tertiaryContainer,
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
            outline = outline,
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
    } else {
        val secondary = if (boost) EinkLightBoostSecondary else EinkLightNormalSecondary
        val primaryContainer = if (boost) EinkLightBoostPrimaryContainer else EinkLightNormalPrimaryContainer
        val secondaryContainer = if (boost) EinkLightBoostSecondaryContainer else EinkLightNormalSecondaryContainer
        val tertiary = if (boost) EinkLightBoostTertiary else EinkLightNormalTertiary
        val tertiaryContainer = if (boost) EinkLightBoostTertiaryContainer else EinkLightNormalTertiaryContainer
        val outline = if (boost) Color.Black else EinkLightNormalOutline
        baseScheme.copy(
            primary = Color.Black,
            onPrimary = Color.White,
            primaryContainer = primaryContainer,
            onPrimaryContainer = Color.Black,
            inversePrimary = Color.White,
            secondary = secondary,
            onSecondary = Color.White,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = Color.Black,
            tertiary = tertiary,
            onTertiary = Color.White,
            tertiaryContainer = tertiaryContainer,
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
            outline = outline,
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

    val named = mapOf(
        EinkColorKeys.BORDER to scheme.outline,
        EinkColorKeys.INK to scheme.onSurface,
        EinkColorKeys.PAPER to scheme.surface,
        EinkColorKeys.BADGE_CONTENT to scheme.onPrimary,
    )
    return ResolvedPackPalette(
        colorScheme = scheme,
        extendColors = extendColors.toGrayscale(),
        namedColors = named,
    )
}

internal fun compileEinkSurfaces(
    @Suppress("UNUSED_PARAMETER") palette: ResolvedPackPalette,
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
            SurfaceSlot.SnackbarError to paperSlot(SchemeColorSlot.SurfaceContainerHigh),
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
            SurfaceSlot.Badge to paperSlot(SchemeColorSlot.Primary),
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
            insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow),
            dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.Surface),
            dividerColor = ColorSpec.Named(EinkColorKeys.BORDER),
            badgeContentColor = ColorSpec.Named(EinkColorKeys.BADGE_CONTENT),
            userBubbleNeutralOnSurface = true,
        ),
    )
}

/**
 * 开发态极端试金石 2（仅 Debug 编入）：电子墨水（E-Ink）。
 * 全色板高对比纯黑白灰阶、0dp 直角、1dp 细线硬边框、零阴影零渐变零模糊、零动画瞬切与全冲突特效非破坏性暂挂。
 */
val DevEinkPack: StylePack = StylePack(
    id = DevEinkId,
    label = "E-Ink（试金石）",
    description = "纯黑白灰阶、1dp 纸墨线框、0ms 瞬时刷新与全特效暂挂（仅 Debug）",
    tuningSchema = DevEinkTuningSchema,
    suspensions = PreferenceSuspensions(
        suspendWallpaper = true,
        suspendAvatarSurge = true,
        suspendMessageAnimation = true,
        suspendScrollBounce = true,
        suspendMessageBubble = true,
        suspendColorSchemeTransition = true,
    ),
    tokens = DevEinkTokens,
    chromeBlurTarget = ChromeBlurTarget.None,
    controlRenderer = DevEinkControlRenderer,
    chromeRenderer = DevEinkPageChromeRenderer,
    chatStageRenderer = DevEinkChatStageRenderer,
    paletteTransform = ::transformEinkPalette,
    surfaceCompiler = ::compileEinkSurfaces,
    previewCard = { palette, isDark -> DevEinkPreviewCard(palette, isDark) },
    isDebugOnly = true,
)
