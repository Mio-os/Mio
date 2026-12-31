package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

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
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.composite.LiquidGlassCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.icon.LiquidGlassIconPack

const val LiquidGlassPackId: String = "mio_liquid_glass"

private object LiquidGlassMetrics {
    val hairline = 0.5.dp
    val borderStrong = 2.dp
    val xsCorner = 6.dp
    val smallCorner = 10.dp
    val mediumCorner = 13.dp
    val largeCorner = 16.dp
    val groupOuterCorner = 13.dp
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

private val LiquidGlassShapes = StyleShapeTokens.fromGeometry(
    xsCorner = LiquidGlassMetrics.xsCorner,
    smallCorner = LiquidGlassMetrics.smallCorner,
    mediumCorner = LiquidGlassMetrics.mediumCorner,
    largeCorner = LiquidGlassMetrics.largeCorner,
    groupOuterCorner = LiquidGlassMetrics.groupOuterCorner,
    groupInnerCorner = LiquidGlassMetrics.groupInnerCorner,
    groupItemSpacing = LiquidGlassMetrics.groupItemSpacing,
    bubbleTailCorner = LiquidGlassMetrics.bubbleTailCorner,
    cornerCurve = CornerCurve.Squircle,
)

private val LiquidGlassTokens = StylePackTokens(
    shapes = LiquidGlassShapes,
    spacing = MioStyleSpacing(
        xxs = LiquidGlassMetrics.spacingXxs, xs = LiquidGlassMetrics.spacingXs, sm = LiquidGlassMetrics.spacingSm,
        s = LiquidGlassMetrics.spacingS, compact = LiquidGlassMetrics.spacingCompact, m = LiquidGlassMetrics.spacingM,
        l = LiquidGlassMetrics.spacingL, xl = LiquidGlassMetrics.spacingXl, xxl = LiquidGlassMetrics.spacingXxl,
        pageSideInset = LiquidGlassMetrics.pageSideInset, pageBottomInset = LiquidGlassMetrics.pageBottomInset,
    ),
    icons = MioStyleIcons(
        xs = LiquidGlassMetrics.iconXs, sm = LiquidGlassMetrics.iconSm, smMd = LiquidGlassMetrics.iconSmMd,
        md = LiquidGlassMetrics.iconMd, lg = LiquidGlassMetrics.iconLg,
    ),
    controls = MioStyleControls(
        heightXs = LiquidGlassMetrics.controlHeightXs, heightSm = LiquidGlassMetrics.controlHeightSm,
        heightMd = LiquidGlassMetrics.controlHeightMd, heightLg = LiquidGlassMetrics.controlHeightLg,
        createToolbarHeight = LiquidGlassMetrics.createToolbarHeight,
        dialogMaxWidthSm = LiquidGlassMetrics.dialogMaxWidthSm, dialogMaxWidthMd = LiquidGlassMetrics.dialogMaxWidthMd,
        dialogMaxWidthLg = LiquidGlassMetrics.dialogMaxWidthLg, popoverMaxHeight = LiquidGlassMetrics.popoverMaxHeight,
    ),
    borders = MioStyleBorders(hairline = LiquidGlassMetrics.hairline, strong = LiquidGlassMetrics.borderStrong),
    baselines = StyleBaselines(
        touchTargetMin = LiquidGlassMetrics.touchTargetMin,
        dialogMinWidth = LiquidGlassMetrics.dialogMinWidth,
        pageSideInset = LiquidGlassMetrics.pageSideInset,
        pageBottomInset = LiquidGlassMetrics.pageBottomInset,
        anchorGap = LiquidGlassMetrics.anchorGap,
        viewportEdgeGap = LiquidGlassMetrics.viewportEdgeGap,
        fabClearance = LiquidGlassMetrics.fabClearance,
        bottomNavClearance = LiquidGlassMetrics.bottomNavClearance,
        segmentTabClearance = LiquidGlassMetrics.segmentTabClearance,
        avatarSize = LiquidGlassMetrics.avatarSize,
        avatarCompactSize = LiquidGlassMetrics.avatarCompactSize,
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

val LiquidGlassPack: StylePack = StylePack(
    id = LiquidGlassPackId,
    label = "液态玻璃",
    description = "无色水晶折射悬浮栏、超椭圆连续圆角与 0.5dp 发丝分组",
    colorPolicy = ColorPolicy.AccentAndTint,
    capabilities = setOf(StyleCapability.Wallpaper, StyleCapability.InkPack),
    tuningSchema = LiquidGlassTuningSchema,
    tokens = LiquidGlassTokens,
    chromeBlurTarget = ChromeBlurTarget.LiveContent,
    iconPack = LiquidGlassIconPack,
    controlRenderer = LiquidGlassControlRenderer,
    compositeRenderer = LiquidGlassCompositeRenderer,
    chromeRenderer = LiquidGlassPageChromeRenderer,
    chatStageRenderer = LiquidGlassChatStageRenderer,
    resolveColors = ::transformLiquidGlassPalette,
    surfaceCompiler = ::compileLiquidGlassSurfaces,
    previewCard = { baseInput -> LiquidGlassPreviewCard(baseInput.scheme, baseInput.isDark) },
)
