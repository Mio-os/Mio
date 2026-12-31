package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleControls
import com.mine.mio.core.designsystem.theme.style.MioStyleIcons
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleBaselines
import com.mine.mio.core.designsystem.theme.style.StyleCapability
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleNavTransitions
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.style.standardAvatarSurgeParam
import com.mine.mio.core.designsystem.theme.style.standardMessageAnimationParam
import com.mine.mio.core.designsystem.theme.style.standardMessageBubbleParam
import com.mine.mio.core.designsystem.theme.style.standardScrollBounceParam
import com.mine.mio.core.designsystem.theme.style.packs.m3e.composite.M3eCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.m3e.icon.M3eIconPack
import com.mine.mio.core.designsystem.theme.resolveInkSlots

const val M3ePackId: String = "mio_m3e"

private object M3eMetrics {
    val xsCorner = 8.dp
    val smallCorner = 12.dp
    val mediumCorner = 16.dp
    val largeCorner = 24.dp
    val groupOuterCorner = 24.dp
    val groupInnerCorner = 4.dp
    val groupPressedCorner = 8.dp
    val groupItemSpacing = 2.dp
    val bubbleTailCorner = 8.dp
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
    val borderHairline = 1.dp
    val borderStrong = 2.dp
    val touchTargetMin = 48.dp
    val dialogMinWidth = 280.dp
    val anchorGap = 6.dp
    val viewportEdgeGap = 12.dp
    val fabClearance = 88.dp
    val bottomNavClearance = 78.dp
    val segmentTabClearance = 108.dp
    val avatarSize = 48.dp
    val avatarCompactSize = 32.dp
}

val M3eTuningSchema: StyleTuningSchema = StyleTuningSchema(
    listOf(
        standardMessageBubbleParam(),
        standardAvatarSurgeParam(),
        standardMessageAnimationParam(),
        standardScrollBounceParam(),
    ),
)

private val M3eShapes = StyleShapeTokens.fromGeometry(
    xsCorner = M3eMetrics.xsCorner,
    smallCorner = M3eMetrics.smallCorner,
    mediumCorner = M3eMetrics.mediumCorner,
    largeCorner = M3eMetrics.largeCorner,
    groupOuterCorner = M3eMetrics.groupOuterCorner,
    groupInnerCorner = M3eMetrics.groupInnerCorner,
    groupItemSpacing = M3eMetrics.groupItemSpacing,
    bubbleTailCorner = M3eMetrics.bubbleTailCorner,
    cornerCurve = CornerCurve.Circular,
    groupPressedCorner = M3eMetrics.groupPressedCorner,
)

private val M3eTokens = StylePackTokens(
    shapes = M3eShapes,
    spacing = MioStyleSpacing(
        xxs = M3eMetrics.spacingXxs, xs = M3eMetrics.spacingXs, sm = M3eMetrics.spacingSm,
        s = M3eMetrics.spacingS, compact = M3eMetrics.spacingCompact, m = M3eMetrics.spacingM,
        l = M3eMetrics.spacingL, xl = M3eMetrics.spacingXl, xxl = M3eMetrics.spacingXxl,
        pageSideInset = M3eMetrics.pageSideInset, pageBottomInset = M3eMetrics.pageBottomInset,
    ),
    icons = MioStyleIcons(
        xs = M3eMetrics.iconXs, sm = M3eMetrics.iconSm, smMd = M3eMetrics.iconSmMd,
        md = M3eMetrics.iconMd, lg = M3eMetrics.iconLg,
    ),
    controls = MioStyleControls(
        heightXs = M3eMetrics.controlHeightXs, heightSm = M3eMetrics.controlHeightSm,
        heightMd = M3eMetrics.controlHeightMd, heightLg = M3eMetrics.controlHeightLg,
        createToolbarHeight = M3eMetrics.createToolbarHeight,
        dialogMaxWidthSm = M3eMetrics.dialogMaxWidthSm, dialogMaxWidthMd = M3eMetrics.dialogMaxWidthMd,
        dialogMaxWidthLg = M3eMetrics.dialogMaxWidthLg, popoverMaxHeight = M3eMetrics.popoverMaxHeight,
    ),
    borders = MioStyleBorders(hairline = M3eMetrics.borderHairline, strong = M3eMetrics.borderStrong),
    baselines = StyleBaselines(
        touchTargetMin = M3eMetrics.touchTargetMin,
        dialogMinWidth = M3eMetrics.dialogMinWidth,
        pageSideInset = M3eMetrics.pageSideInset,
        pageBottomInset = M3eMetrics.pageBottomInset,
        anchorGap = M3eMetrics.anchorGap,
        viewportEdgeGap = M3eMetrics.viewportEdgeGap,
        fabClearance = M3eMetrics.fabClearance,
        bottomNavClearance = M3eMetrics.bottomNavClearance,
        segmentTabClearance = M3eMetrics.segmentTabClearance,
        avatarSize = M3eMetrics.avatarSize,
        avatarCompactSize = M3eMetrics.avatarCompactSize,
    ),
    typography = StyleTypographyTokens(
        fontFamily = FontFamily.SansSerif,
        codeFontFamily = JetBrainsMono,
        useExpressiveTypography = true,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Expressive,
        pressFeedback = PressFeedback.Scale(),
        colorTransitionMs = DefaultColorTransitionMs,
        navTransitions = StyleNavTransitions.Standard,
    ),
)

val M3ePack: StylePack = StylePack(
    id = M3ePackId,
    label = "Material 3 Expressive",
    description = "Google 原生弹性物理、按压形态变形、强调排版与明快色调层级",
    colorPolicy = ColorPolicy.Full,
    capabilities = setOf(StyleCapability.Wallpaper, StyleCapability.InkPack),
    tuningSchema = M3eTuningSchema,
    tokens = M3eTokens,
    chromeBlurTarget = ChromeBlurTarget.None,
    iconPack = M3eIconPack,
    controlRenderer = M3eControlRenderer,
    compositeRenderer = M3eCompositeRenderer,
    chromeRenderer = M3ePageChromeRenderer,
    chatStageRenderer = M3eChatStageRenderer,
    resolveColors = { baseInput, _ ->
        val resolvedText = baseInput.textColors
        ResolvedStyleColors(
            colorScheme = baseInput.scheme,
            textColors = resolvedText,
            extendColors = baseInput.extendColors,
            codeHighlightColors = baseInput.codeHighlightColors.copy(fallback = baseInput.scheme.onSurface),
            flow = baseInput.flow,
            ink = resolveInkSlots(baseInput.ink, baseInput.isDark, resolvedText.primary, resolvedText.secondary),
            namedColors = emptyMap(),
        )
    },
    surfaceCompiler = ::compileM3eSurfaces,
    previewCard = { baseInput -> M3ePreviewCard(baseInput.scheme, baseInput.isDark) },
)
