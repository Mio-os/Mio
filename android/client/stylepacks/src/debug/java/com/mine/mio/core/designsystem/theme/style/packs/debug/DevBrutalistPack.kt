package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.Dimens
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
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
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
    cornerCurve = CornerCurve.Cut,
)

private val DevBrutalistTokens = StylePackTokens(
    shapes = DevBrutalistShapes,
    spacing = MioStyleSpacing(
        xxs = Dimens.spacingXxs, xs = Dimens.spacingXs, sm = Dimens.spacingSm,
        s = Dimens.spacingS, compact = Dimens.spacingCompact, m = Dimens.spacingM,
        l = Dimens.spacingL, xl = Dimens.spacingLg, xxl = Dimens.spacingXl,
        pageSideInset = Dimens.pageSideInset, pageBottomInset = Dimens.pageBottomInset,
    ),
    icons = MioStyleIcons(
        xs = Dimens.iconXs, sm = Dimens.iconSmall, smMd = Dimens.iconSmMd,
        md = Dimens.circleButtonIconMedium, lg = Dimens.iconMedium,
    ),
    controls = MioStyleControls(
        heightXs = Dimens.controlHeightXs, heightSm = Dimens.valuePillHeight,
        heightMd = Dimens.compactFieldMinHeight, heightLg = Dimens.entityCardMoreSize,
        createToolbarHeight = Dimens.createToolbarHeight,
        dialogMaxWidthSm = Dimens.dialogMaxWidthSm, dialogMaxWidthMd = Dimens.dialogMaxWidthMd,
        dialogMaxWidthLg = Dimens.dialogMaxWidthLg, popoverMaxHeight = Dimens.popoverMaxHeight,
    ),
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
    resolveColors = ::transformBrutalistPalette,
    surfaceCompiler = ::compileBrutalistSurfaces,
    previewCard = { baseInput -> DevBrutalistPreviewCard(baseInput.scheme, baseInput.isDark) },
    isDebugOnly = true,
)
