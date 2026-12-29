package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleControls
import com.mine.mio.core.designsystem.theme.style.MioStyleIcons
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleNavTransitions
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens

internal const val DevEinkId = "dev_eink"
internal const val EinkKeyContrastBoost = "contrast_boost"

private val EinkZeroCornerDp = 0.dp
private val EinkGroupSpacingDp = 4.dp
private val EinkHairlineDp = 1.dp
private val EinkStrongBorderDp = 2.dp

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

private val DevEinkShapes = StyleShapeTokens.fromGeometry(
    xsCorner = EinkZeroCornerDp,
    smallCorner = EinkZeroCornerDp,
    mediumCorner = EinkZeroCornerDp,
    largeCorner = EinkZeroCornerDp,
    groupOuterCorner = EinkZeroCornerDp,
    groupInnerCorner = EinkZeroCornerDp,
    groupItemSpacing = EinkGroupSpacingDp,
    bubbleTailCorner = EinkZeroCornerDp,
    cornerCurve = CornerCurve.Cut,
)

private val DevEinkTokens = StylePackTokens(
    shapes = DevEinkShapes,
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

/**
 * 开发态极端试金石 2（仅 Debug 编入）：电子墨水（E-Ink）。
 * 全色板高对比纯黑白灰阶、0dp 直角、1dp 细线硬边框、零阴影零渐变零模糊、零动画瞬切与全冲突特效非破坏性暂挂。
 */
val DevEinkPack: StylePack = StylePack(
    id = DevEinkId,
    label = "E-Ink（试金石）",
    description = "纯黑白灰阶、1dp 纸墨线框、0ms 瞬时刷新与全特效暂挂（仅 Debug）",
    colorPolicy = ColorPolicy.Locked,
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
    resolveColors = ::transformEinkPalette,
    surfaceCompiler = ::compileEinkSurfaces,
    previewCard = { baseInput -> DevEinkPreviewCard(baseInput.scheme, baseInput.isDark) },
    isDebugOnly = true,
)
