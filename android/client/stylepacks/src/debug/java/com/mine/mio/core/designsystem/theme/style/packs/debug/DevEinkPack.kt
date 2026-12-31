package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleControls
import com.mine.mio.core.designsystem.theme.style.MioStyleIcons
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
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
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkCompositeRenderer
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkIconPack
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkPreviewCard

internal const val DevEinkId = "dev_eink"
internal const val EinkKeyContrastBoost = "contrast_boost"

private object EinkMetrics {
    val zeroCorner = 0.dp
    val groupSpacing = 4.dp
    val hairline = 1.dp
    val strongBorder = 2.dp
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
    val anchorGap = 4.dp
    val viewportEdgeGap = 8.dp
    val fabClearance = 88.dp
    val bottomNavClearance = 56.dp
    val segmentTabClearance = 108.dp
    val avatarSize = 48.dp
    val avatarCompactSize = 32.dp
}

val DevEinkTuningSchema: StyleTuningSchema = StyleTuningSchema(
    listOf(
        StyleTuningParam.BooleanToggle(
            key = EinkKeyContrastBoost,
            label = "高对比墨水增强",
            description = "拉高次级文本与 1dp 细线边框对比度，适合电子墨水阅读",
            defaultValue = true,
            section = StyleSettingSections.DISPLAY,
        ),
    ),
)

private val DevEinkShapes = StyleShapeTokens.fromGeometry(
    xsCorner = EinkMetrics.zeroCorner,
    smallCorner = EinkMetrics.zeroCorner,
    mediumCorner = EinkMetrics.zeroCorner,
    largeCorner = EinkMetrics.zeroCorner,
    groupOuterCorner = EinkMetrics.zeroCorner,
    groupInnerCorner = EinkMetrics.zeroCorner,
    groupItemSpacing = EinkMetrics.groupSpacing,
    bubbleTailCorner = EinkMetrics.zeroCorner,
    cornerCurve = CornerCurve.Cut,
)

private val DevEinkTokens = StylePackTokens(
    shapes = DevEinkShapes,
    spacing = MioStyleSpacing(
        xxs = EinkMetrics.spacingXxs, xs = EinkMetrics.spacingXs, sm = EinkMetrics.spacingSm,
        s = EinkMetrics.spacingS, compact = EinkMetrics.spacingCompact, m = EinkMetrics.spacingM,
        l = EinkMetrics.spacingL, xl = EinkMetrics.spacingXl, xxl = EinkMetrics.spacingXxl,
        pageSideInset = EinkMetrics.pageSideInset, pageBottomInset = EinkMetrics.pageBottomInset,
    ),
    icons = MioStyleIcons(
        xs = EinkMetrics.iconXs, sm = EinkMetrics.iconSm, smMd = EinkMetrics.iconSmMd,
        md = EinkMetrics.iconMd, lg = EinkMetrics.iconLg,
    ),
    controls = MioStyleControls(
        heightXs = EinkMetrics.controlHeightXs, heightSm = EinkMetrics.controlHeightSm,
        heightMd = EinkMetrics.controlHeightMd, heightLg = EinkMetrics.controlHeightLg,
        createToolbarHeight = EinkMetrics.createToolbarHeight,
        dialogMaxWidthSm = EinkMetrics.dialogMaxWidthSm, dialogMaxWidthMd = EinkMetrics.dialogMaxWidthMd,
        dialogMaxWidthLg = EinkMetrics.dialogMaxWidthLg, popoverMaxHeight = EinkMetrics.popoverMaxHeight,
    ),
    borders = MioStyleBorders(
        hairline = EinkMetrics.hairline,
        strong = EinkMetrics.strongBorder,
    ),
    baselines = StyleBaselines(
        touchTargetMin = EinkMetrics.touchTargetMin,
        dialogMinWidth = EinkMetrics.dialogMinWidth,
        pageSideInset = EinkMetrics.pageSideInset,
        pageBottomInset = EinkMetrics.pageBottomInset,
        anchorGap = EinkMetrics.anchorGap,
        viewportEdgeGap = EinkMetrics.viewportEdgeGap,
        fabClearance = EinkMetrics.fabClearance,
        bottomNavClearance = EinkMetrics.bottomNavClearance,
        segmentTabClearance = EinkMetrics.segmentTabClearance,
        avatarSize = EinkMetrics.avatarSize,
        avatarCompactSize = EinkMetrics.avatarCompactSize,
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

/**
 * 开发态极端试金石 2（仅 Debug 编入）：电子墨水（E-Ink）。
 * 全色板高对比纯黑白灰阶、0dp 直角、1dp 细线硬边框、零阴影零渐变零模糊、零动画瞬切与纯文档流舞台。
 */
val DevEinkPack: StylePack = StylePack(
    id = DevEinkId,
    label = "E-Ink（试金石）",
    description = "纯黑白灰阶、1dp 纸墨线框、0ms 瞬时刷新与纯文档流阅读（仅 Debug）",
    colorPolicy = ColorPolicy.Locked,
    capabilities = emptySet(),
    tuningSchema = DevEinkTuningSchema,
    tokens = DevEinkTokens,
    chromeBlurTarget = ChromeBlurTarget.None,
    iconPack = DevEinkIconPack,
    controlRenderer = DevEinkControlRenderer,
    compositeRenderer = DevEinkCompositeRenderer,
    chromeRenderer = DevEinkPageChromeRenderer,
    chatStageRenderer = DevEinkChatStageRenderer,
    resolveColors = ::transformEinkPalette,
    surfaceCompiler = ::compileEinkSurfaces,
    previewCard = { baseInput -> DevEinkPreviewCard(baseInput.scheme, baseInput.isDark) },
    isDebugOnly = true,
)
