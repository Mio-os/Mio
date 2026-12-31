package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.JetBrainsMono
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
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.composite.NeumorphismCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.icon.NeumorphismIconPack

const val NeumorphismPackId: String = "mio_neumorphism"

private object NeumorphismMetrics {
    val xsCorner = 10.dp
    val smallCorner = 12.dp
    val mediumCorner = 15.dp
    val largeCorner = 18.dp
    val groupOuterCorner = 18.dp
    val groupInnerCorner = 14.dp
    val groupItemSpacing = 12.dp
    val bubbleTailCorner = 11.dp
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

private val NeumorphismShapes = StyleShapeTokens.fromGeometry(
    xsCorner = NeumorphismMetrics.xsCorner,
    smallCorner = NeumorphismMetrics.smallCorner,
    mediumCorner = NeumorphismMetrics.mediumCorner,
    largeCorner = NeumorphismMetrics.largeCorner,
    groupOuterCorner = NeumorphismMetrics.groupOuterCorner,
    groupInnerCorner = NeumorphismMetrics.groupInnerCorner,
    groupItemSpacing = NeumorphismMetrics.groupItemSpacing,
    bubbleTailCorner = NeumorphismMetrics.bubbleTailCorner,
    cornerCurve = CornerCurve.Circular,
)

private val NeumorphismTokens = StylePackTokens(
    shapes = NeumorphismShapes,
    spacing = MioStyleSpacing(
        xxs = NeumorphismMetrics.spacingXxs, xs = NeumorphismMetrics.spacingXs, sm = NeumorphismMetrics.spacingSm,
        s = NeumorphismMetrics.spacingS, compact = NeumorphismMetrics.spacingCompact, m = NeumorphismMetrics.spacingM,
        l = NeumorphismMetrics.spacingL, xl = NeumorphismMetrics.spacingXl, xxl = NeumorphismMetrics.spacingXxl,
        pageSideInset = NeumorphismMetrics.pageSideInset, pageBottomInset = NeumorphismMetrics.pageBottomInset,
    ),
    icons = MioStyleIcons(
        xs = NeumorphismMetrics.iconXs, sm = NeumorphismMetrics.iconSm, smMd = NeumorphismMetrics.iconSmMd,
        md = NeumorphismMetrics.iconMd, lg = NeumorphismMetrics.iconLg,
    ),
    controls = MioStyleControls(
        heightXs = NeumorphismMetrics.controlHeightXs, heightSm = NeumorphismMetrics.controlHeightSm,
        heightMd = NeumorphismMetrics.controlHeightMd, heightLg = NeumorphismMetrics.controlHeightLg,
        createToolbarHeight = NeumorphismMetrics.createToolbarHeight,
        dialogMaxWidthSm = NeumorphismMetrics.dialogMaxWidthSm, dialogMaxWidthMd = NeumorphismMetrics.dialogMaxWidthMd,
        dialogMaxWidthLg = NeumorphismMetrics.dialogMaxWidthLg, popoverMaxHeight = NeumorphismMetrics.popoverMaxHeight,
    ),
    borders = MioStyleBorders(hairline = NeumorphismMetrics.borderHairline, strong = NeumorphismMetrics.borderStrong),
    baselines = StyleBaselines(
        touchTargetMin = NeumorphismMetrics.touchTargetMin,
        dialogMinWidth = NeumorphismMetrics.dialogMinWidth,
        pageSideInset = NeumorphismMetrics.pageSideInset,
        pageBottomInset = NeumorphismMetrics.pageBottomInset,
        anchorGap = NeumorphismMetrics.anchorGap,
        viewportEdgeGap = NeumorphismMetrics.viewportEdgeGap,
        fabClearance = NeumorphismMetrics.fabClearance,
        bottomNavClearance = NeumorphismMetrics.bottomNavClearance,
        segmentTabClearance = NeumorphismMetrics.segmentTabClearance,
        avatarSize = NeumorphismMetrics.avatarSize,
        avatarCompactSize = NeumorphismMetrics.avatarCompactSize,
    ),
    typography = StyleTypographyTokens(
        fontFamily = FontFamily.SansSerif,
        codeFontFamily = JetBrainsMono,
        useExpressiveTypography = false,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Smooth,
        pressFeedback = PressFeedback.FlipInset,
        colorTransitionMs = DefaultColorTransitionMs,
        navTransitions = StyleNavTransitions.Standard,
    ),
)

val NeumorphismPack: StylePack = StylePack(
    id = NeumorphismPackId,
    label = "纯新拟态",
    description = "同色一体哑光母板、双影微浮雕、2dp 蚀刻缝与柔和尾角",
    colorPolicy = ColorPolicy.AccentAndTint,
    capabilities = setOf(StyleCapability.InkPack),
    tuningSchema = NeumorphismTuningSchema,
    tokens = NeumorphismTokens,
    chromeBlurTarget = ChromeBlurTarget.None,
    iconPack = NeumorphismIconPack,
    controlRenderer = NeumorphismControlRenderer,
    compositeRenderer = NeumorphismCompositeRenderer,
    chromeRenderer = NeumorphismPageChromeRenderer,
    chatStageRenderer = NeumorphismChatStageRenderer,
    resolveColors = ::transformMonolithPalette,
    surfaceCompiler = ::compileNeumorphismSurfaces,
    previewCard = { baseInput -> NeumorphismPreviewCard(baseInput.scheme, baseInput.isDark) },
)
