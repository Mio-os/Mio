package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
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

private val LiquidGlassHairline = 0.5.dp
private val LiquidGlassXsCorner = 6.dp
private val LiquidGlassSmallCorner = 10.dp
private val LiquidGlassMediumCorner = 13.dp
private val LiquidGlassLargeCorner = 16.dp
private val LiquidGlassGroupOuterCorner = 13.dp
private val LiquidGlassGroupInnerCorner = 4.dp
private val LiquidGlassGroupItemSpacing = 2.dp
private val LiquidGlassBubbleTailCorner = 6.dp

private val LiquidGlassShapes = StyleShapeTokens.fromGeometry(
    xsCorner = LiquidGlassXsCorner,
    smallCorner = LiquidGlassSmallCorner,
    mediumCorner = LiquidGlassMediumCorner,
    largeCorner = LiquidGlassLargeCorner,
    groupOuterCorner = LiquidGlassGroupOuterCorner,
    groupInnerCorner = LiquidGlassGroupInnerCorner,
    groupItemSpacing = LiquidGlassGroupItemSpacing,
    bubbleTailCorner = LiquidGlassBubbleTailCorner,
    cornerCurve = CornerCurve.Squircle,
)

private val LiquidGlassTokens = StylePackTokens(
    shapes = LiquidGlassShapes,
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
    borders = MioStyleBorders(hairline = LiquidGlassHairline, strong = Dimens.borderStrong),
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
    id = EffectSettings.LIQUID_GLASS_STYLE_KIT_ID,
    label = "液态玻璃",
    description = "无色水晶折射悬浮栏、超椭圆连续圆角与 0.5dp 发丝分组",
    colorPolicy = ColorPolicy.AccentAndTint,
    tuningSchema = LiquidGlassTuningSchema,
    suspensions = PreferenceSuspensions.None,
    tokens = LiquidGlassTokens,
    chromeBlurTarget = ChromeBlurTarget.LiveContent,
    controlRenderer = LiquidGlassControlRenderer,
    chromeRenderer = LiquidGlassPageChromeRenderer,
    resolveColors = ::transformLiquidGlassPalette,
    surfaceCompiler = ::compileLiquidGlassSurfaces,
    previewCard = { baseInput -> LiquidGlassPreviewCard(baseInput.scheme, baseInput.isDark) },
)
