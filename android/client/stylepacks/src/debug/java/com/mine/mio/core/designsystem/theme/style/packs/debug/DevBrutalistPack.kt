package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleControls
import com.mine.mio.core.designsystem.theme.style.MioStyleIcons
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.ShadowLayerSpec
import com.mine.mio.core.designsystem.theme.style.StrokeSpec
import com.mine.mio.core.designsystem.theme.style.StyleBaselines
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleNavTransitions
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleSettingSections
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.floatTuning
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistIconPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistPreviewCard
import com.mine.mio.core.designsystem.theme.style.standardMessageAnimationParam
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
private const val BrutalistReadOnlyBorderAlpha = 0.6f

private object BrutalistMetrics {
    val zeroCorner = 0.dp
    val groupItemSpacing = 8.dp
    val hairline = 2.dp
    val strongBorder = 3.dp
    val pressOffset = 3.dp
    val spacingXxs = 2.dp
    val spacingXs = 4.dp
    val spacingSm = 6.dp
    val spacingS = 8.dp
    val spacingCompact = 10.dp
    val spacingM = 12.dp
    val spacingL = 16.dp
    val spacingXl = 20.dp
    val spacingXxl = 24.dp
    val pageSideInset = 16.dp
    val pageBottomInset = 8.dp
    val iconXs = 14.dp
    val iconSm = 16.dp
    val iconSmMd = 18.dp
    val iconMd = 20.dp
    val iconLg = 24.dp
    val controlHeightXs = 28.dp
    val controlHeightSm = 32.dp
    val controlHeightMd = 36.dp
    val controlHeightLg = 40.dp
    val createToolbarHeight = 56.dp
    val dialogMaxWidthSm = 360.dp
    val dialogMaxWidthMd = 460.dp
    val dialogMaxWidthLg = 560.dp
    val popoverMaxHeight = 420.dp
    val touchTargetMin = 44.dp
    val dialogMinWidth = 280.dp
    val anchorGap = 6.dp
    val viewportEdgeGap = 12.dp
    val fabClearance = 88.dp
    val bottomNavClearance = 68.dp
    val segmentTabClearance = 108.dp
    val avatarSize = 48.dp
    val avatarCompactSize = 32.dp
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
            section = StyleSettingSections.SURFACE,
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
            section = StyleSettingSections.SURFACE,
        ),
        standardMessageAnimationParam(),
    ),
)

private val DevBrutalistShapes = StyleShapeTokens.fromGeometry(
    xsCorner = BrutalistMetrics.zeroCorner,
    smallCorner = BrutalistMetrics.zeroCorner,
    mediumCorner = BrutalistMetrics.zeroCorner,
    largeCorner = BrutalistMetrics.zeroCorner,
    groupOuterCorner = BrutalistMetrics.zeroCorner,
    groupInnerCorner = BrutalistMetrics.zeroCorner,
    groupItemSpacing = BrutalistMetrics.groupItemSpacing,
    bubbleTailCorner = BrutalistMetrics.zeroCorner,
    cornerCurve = CornerCurve.Cut,
)

private val DevBrutalistTokens = StylePackTokens(
    shapes = DevBrutalistShapes,
    spacing = MioStyleSpacing(
        xxs = BrutalistMetrics.spacingXxs, xs = BrutalistMetrics.spacingXs, sm = BrutalistMetrics.spacingSm,
        s = BrutalistMetrics.spacingS, compact = BrutalistMetrics.spacingCompact, m = BrutalistMetrics.spacingM,
        l = BrutalistMetrics.spacingL, xl = BrutalistMetrics.spacingXl, xxl = BrutalistMetrics.spacingXxl,
        pageSideInset = BrutalistMetrics.pageSideInset, pageBottomInset = BrutalistMetrics.pageBottomInset,
    ),
    icons = MioStyleIcons(
        xs = BrutalistMetrics.iconXs, sm = BrutalistMetrics.iconSm, smMd = BrutalistMetrics.iconSmMd,
        md = BrutalistMetrics.iconMd, lg = BrutalistMetrics.iconLg,
    ),
    controls = MioStyleControls(
        heightXs = BrutalistMetrics.controlHeightXs, heightSm = BrutalistMetrics.controlHeightSm,
        heightMd = BrutalistMetrics.controlHeightMd, heightLg = BrutalistMetrics.controlHeightLg,
        createToolbarHeight = BrutalistMetrics.createToolbarHeight,
        dialogMaxWidthSm = BrutalistMetrics.dialogMaxWidthSm, dialogMaxWidthMd = BrutalistMetrics.dialogMaxWidthMd,
        dialogMaxWidthLg = BrutalistMetrics.dialogMaxWidthLg, popoverMaxHeight = BrutalistMetrics.popoverMaxHeight,
    ),
    borders = MioStyleBorders(
        hairline = BrutalistMetrics.hairline,
        strong = BrutalistMetrics.strongBorder,
    ),
    baselines = StyleBaselines(
        touchTargetMin = BrutalistMetrics.touchTargetMin,
        dialogMinWidth = BrutalistMetrics.dialogMinWidth,
        pageSideInset = BrutalistMetrics.pageSideInset,
        pageBottomInset = BrutalistMetrics.pageBottomInset,
        anchorGap = BrutalistMetrics.anchorGap,
        viewportEdgeGap = BrutalistMetrics.viewportEdgeGap,
        fabClearance = BrutalistMetrics.fabClearance,
        bottomNavClearance = BrutalistMetrics.bottomNavClearance,
        segmentTabClearance = BrutalistMetrics.segmentTabClearance,
        avatarSize = BrutalistMetrics.avatarSize,
        avatarCompactSize = BrutalistMetrics.avatarCompactSize,
    ),
    typography = StyleTypographyTokens(
        fontFamily = JetBrainsMono,
        codeFontFamily = JetBrainsMono,
        useExpressiveTypography = false,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Stepped,
        pressFeedback = PressFeedback.HardOffset(dx = BrutalistMetrics.pressOffset, dy = BrutalistMetrics.pressOffset),
        colorTransitionMs = DefaultColorTransitionMs,
        navTransitions = StyleNavTransitions.Standard,
    ),
)

internal fun compileBrutalistSurfaces(
    @Suppress("UNUSED_PARAMETER") colors: ResolvedStyleColors,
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
            staticBackdropBlurDp = 0f,
            pageCanvasColor = ColorSpec.Scheme(SchemeColorSlot.Background),
            cardContainerColor = ColorSpec.Scheme(SchemeColorSlot.Surface),
            insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceVariant),
            dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.Surface),
            dividerColor = ColorSpec.Named(BrutalistColorKeys.BORDER),
            badgeContentColor = ColorSpec.Named(BrutalistColorKeys.BADGE_CONTENT),
            etchedDividerDark = ColorSpec.Named(BrutalistColorKeys.BORDER),
            etchedDividerLight = ColorSpec.Named(BrutalistColorKeys.BORDER),
            selectedCardContentColor = ColorSpec.Scheme(
                if (isDark) SchemeColorSlot.OnSecondaryContainer else SchemeColorSlot.OnPrimaryContainer,
            ),
            fieldContainerColor = ColorSpec.Absolute(0x00000000L),
            fieldBorderColor = ColorSpec.Scheme(SchemeColorSlot.Outline),
            fieldFocusedBorderColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
            fieldReadOnlyBorderColor = ColorSpec.WithAlpha(
                ColorSpec.Scheme(SchemeColorSlot.Outline),
                BrutalistReadOnlyBorderAlpha,
            ),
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
    colorPolicy = ColorPolicy.Locked,
    capabilities = emptySet(),
    tuningSchema = DevBrutalistTuningSchema,
    tokens = DevBrutalistTokens,
    chromeBlurTarget = ChromeBlurTarget.None,
    iconPack = DevBrutalistIconPack,
    controlRenderer = DevBrutalistControlRenderer,
    compositeRenderer = DevBrutalistCompositeRenderer,
    chromeRenderer = DevBrutalistPageChromeRenderer,
    chatStageRenderer = DevBrutalistChatStageRenderer,
    resolveColors = ::transformBrutalistPalette,
    surfaceCompiler = ::compileBrutalistSurfaces,
    previewCard = { baseInput -> DevBrutalistPreviewCard(baseInput.scheme, baseInput.isDark) },
    isDebugOnly = true,
)
