package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ClassicPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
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
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.model.EffectSettings

private val NeumorphismXsCorner = 10.dp
private val NeumorphismSmallCorner = 12.dp
private val NeumorphismMediumCorner = 15.dp
private val NeumorphismLargeCorner = 18.dp
private val NeumorphismGroupOuterCorner = 18.dp
private val NeumorphismGroupInnerCorner = 14.dp
private val NeumorphismGroupItemSpacing = 12.dp
private val NeumorphismBubbleTailCorner = 11.dp
private val NeumorphismPageSideInset = 16.dp

private val NeumorphismShapes = StyleShapeTokens.fromGeometry(
    xsCorner = NeumorphismXsCorner,
    smallCorner = NeumorphismSmallCorner,
    mediumCorner = NeumorphismMediumCorner,
    largeCorner = NeumorphismLargeCorner,
    groupOuterCorner = NeumorphismGroupOuterCorner,
    groupInnerCorner = NeumorphismGroupInnerCorner,
    groupItemSpacing = NeumorphismGroupItemSpacing,
    bubbleTailCorner = NeumorphismBubbleTailCorner,
    cornerCurve = CornerCurve.Circular,
)

private val NeumorphismTokens = StylePackTokens(
    shapes = NeumorphismShapes,
    spacing = MioStyleSpacing(
        xxs = Dimens.spacingXxs, xs = Dimens.spacingXs, sm = Dimens.spacingSm,
        s = Dimens.spacingS, compact = Dimens.spacingCompact, m = Dimens.spacingM,
        l = Dimens.spacingL, xl = Dimens.spacingLg, xxl = Dimens.spacingXl,
        pageSideInset = NeumorphismPageSideInset, pageBottomInset = Dimens.pageBottomInset,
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
    borders = MioStyleBorders(hairline = Dimens.borderHairline, strong = Dimens.borderStrong),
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
    id = EffectSettings.NEUMORPHISM_STYLE_KIT_ID,
    label = "纯新拟态",
    description = "同色一体哑光母板、双影微浮雕、2dp 蚀刻缝与柔和尾角",
    colorPolicy = ColorPolicy.AccentAndTint,
    tuningSchema = NeumorphismTuningSchema,
    suspensions = PreferenceSuspensions(suspendWallpaper = true),
    tokens = NeumorphismTokens,
    chromeBlurTarget = ChromeBlurTarget.None,
    controlRenderer = NeumorphismControlRenderer,
    chromeRenderer = ClassicPageChromeRenderer,
    resolveColors = ::transformMonolithPalette,
    surfaceCompiler = ::compileNeumorphismSurfaces,
    previewCard = { baseInput -> NeumorphismPreviewCard(baseInput.scheme, baseInput.isDark) },
)
