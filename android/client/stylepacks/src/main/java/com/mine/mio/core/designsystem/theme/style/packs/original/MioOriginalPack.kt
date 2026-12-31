package com.mine.mio.core.designsystem.theme.style.packs.original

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
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.style.packs.original.composite.OriginalCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.original.icon.OriginalIconPack
import com.mine.mio.core.designsystem.theme.resolveInkSlots

const val MioOriginalPackId: String = "mio_floating"

private object OriginalMetrics {
    val xsCorner = 6.dp
    val smallCorner = 8.dp
    val mediumCorner = 12.dp
    val largeCorner = 16.dp
    val groupOuterCorner = 20.dp
    val groupInnerCorner = 4.dp
    val groupItemSpacing = 2.dp
    val bubbleTailCorner = 6.dp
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
    val touchTargetMin = 44.dp
    val dialogMinWidth = 280.dp
    val anchorGap = 6.dp
    val viewportEdgeGap = 12.dp
    val fabClearance = 88.dp
    val bottomNavClearance = 74.dp
    val segmentTabClearance = 108.dp
    val avatarSize = 48.dp
    val avatarCompactSize = 32.dp
}

private val OriginalShapes = StyleShapeTokens.fromGeometry(
    xsCorner = OriginalMetrics.xsCorner,
    smallCorner = OriginalMetrics.smallCorner,
    mediumCorner = OriginalMetrics.mediumCorner,
    largeCorner = OriginalMetrics.largeCorner,
    groupOuterCorner = OriginalMetrics.groupOuterCorner,
    groupInnerCorner = OriginalMetrics.groupInnerCorner,
    groupItemSpacing = OriginalMetrics.groupItemSpacing,
    bubbleTailCorner = OriginalMetrics.bubbleTailCorner,
    cornerCurve = CornerCurve.Circular,
)

private val OriginalTokens = StylePackTokens(
    shapes = OriginalShapes,
    spacing = MioStyleSpacing(
        xxs = OriginalMetrics.spacingXxs, xs = OriginalMetrics.spacingXs, sm = OriginalMetrics.spacingSm,
        s = OriginalMetrics.spacingS, compact = OriginalMetrics.spacingCompact, m = OriginalMetrics.spacingM,
        l = OriginalMetrics.spacingL, xl = OriginalMetrics.spacingXl, xxl = OriginalMetrics.spacingXxl,
        pageSideInset = OriginalMetrics.pageSideInset, pageBottomInset = OriginalMetrics.pageBottomInset,
    ),
    icons = MioStyleIcons(
        xs = OriginalMetrics.iconXs, sm = OriginalMetrics.iconSm, smMd = OriginalMetrics.iconSmMd,
        md = OriginalMetrics.iconMd, lg = OriginalMetrics.iconLg,
    ),
    controls = MioStyleControls(
        heightXs = OriginalMetrics.controlHeightXs, heightSm = OriginalMetrics.controlHeightSm,
        heightMd = OriginalMetrics.controlHeightMd, heightLg = OriginalMetrics.controlHeightLg,
        createToolbarHeight = OriginalMetrics.createToolbarHeight,
        dialogMaxWidthSm = OriginalMetrics.dialogMaxWidthSm, dialogMaxWidthMd = OriginalMetrics.dialogMaxWidthMd,
        dialogMaxWidthLg = OriginalMetrics.dialogMaxWidthLg, popoverMaxHeight = OriginalMetrics.popoverMaxHeight,
    ),
    borders = MioStyleBorders(hairline = OriginalMetrics.borderHairline, strong = OriginalMetrics.borderStrong),
    baselines = StyleBaselines(
        touchTargetMin = OriginalMetrics.touchTargetMin,
        dialogMinWidth = OriginalMetrics.dialogMinWidth,
        pageSideInset = OriginalMetrics.pageSideInset,
        pageBottomInset = OriginalMetrics.pageBottomInset,
        anchorGap = OriginalMetrics.anchorGap,
        viewportEdgeGap = OriginalMetrics.viewportEdgeGap,
        fabClearance = OriginalMetrics.fabClearance,
        bottomNavClearance = OriginalMetrics.bottomNavClearance,
        segmentTabClearance = OriginalMetrics.segmentTabClearance,
        avatarSize = OriginalMetrics.avatarSize,
        avatarCompactSize = OriginalMetrics.avatarCompactSize,
    ),
    typography = StyleTypographyTokens(
        fontFamily = FontFamily.SansSerif,
        codeFontFamily = JetBrainsMono,
        useExpressiveTypography = false,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Smooth,
        pressFeedback = PressFeedback.Scale(),
        colorTransitionMs = DefaultColorTransitionMs,
        navTransitions = StyleNavTransitions.Standard,
    ),
)

val MioOriginalPack: StylePack = StylePack(
    id = MioOriginalPackId,
    label = "Mio 原风",
    description = "透明悬浮大标题、纯背景毛玻璃与拼合圆角分组",
    colorPolicy = ColorPolicy.Full,
    capabilities = setOf(StyleCapability.Wallpaper, StyleCapability.InkPack),
    tuningSchema = OriginalTuningSchema,
    tokens = OriginalTokens,
    chromeBlurTarget = ChromeBlurTarget.BackgroundOnly,
    iconPack = OriginalIconPack,
    controlRenderer = OriginalControlRenderer,
    compositeRenderer = OriginalCompositeRenderer,
    chromeRenderer = OriginalPageChromeRenderer,
    chatStageRenderer = OriginalChatStageRenderer,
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
    surfaceCompiler = ::compileOriginalSurfaces,
    previewCard = { baseInput -> OriginalPreviewCard(baseInput.scheme, baseInput.isDark) },
)
