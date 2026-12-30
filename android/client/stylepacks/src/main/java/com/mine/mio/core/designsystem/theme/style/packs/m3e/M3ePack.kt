package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.Dimens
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
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleNavTransitions
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.EffectSettings

private val M3eXsCorner = 8.dp
private val M3eSmallCorner = 12.dp
private val M3eMediumCorner = 16.dp
private val M3eLargeCorner = 24.dp
private val M3eGroupOuterCorner = 24.dp
private val M3eGroupInnerCorner = 4.dp
private val M3eGroupItemSpacing = 2.dp
private val M3eBubbleTailCorner = 8.dp

private val M3eShapes = StyleShapeTokens.fromGeometry(
    xsCorner = M3eXsCorner,
    smallCorner = M3eSmallCorner,
    mediumCorner = M3eMediumCorner,
    largeCorner = M3eLargeCorner,
    groupOuterCorner = M3eGroupOuterCorner,
    groupInnerCorner = M3eGroupInnerCorner,
    groupItemSpacing = M3eGroupItemSpacing,
    bubbleTailCorner = M3eBubbleTailCorner,
    cornerCurve = CornerCurve.Circular,
)

private val M3eTokens = StylePackTokens(
    shapes = M3eShapes,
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
    borders = MioStyleBorders(hairline = Dimens.borderHairline, strong = Dimens.borderStrong),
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
    id = EffectSettings.M3E_STYLE_KIT_ID,
    label = "Material 3 Expressive",
    description = "Google 原生弹性物理、按压形态变形、强调排版与明快色调层级",
    colorPolicy = ColorPolicy.Full,
    tuningSchema = StyleTuningSchema.Empty,
    suspensions = PreferenceSuspensions.None,
    tokens = M3eTokens,
    chromeBlurTarget = ChromeBlurTarget.None,
    controlRenderer = M3eControlRenderer,
    chromeRenderer = M3ePageChromeRenderer,
    chatStageRenderer = M3eChatStageRenderer,
    resolveColors = { baseInput, _ ->
        ResolvedStyleColors(
            colorScheme = baseInput.scheme,
            textColors = textColors(baseInput.scheme, baseInput.extendColors),
            extendColors = baseInput.extendColors,
            codeHighlightColors = baseInput.codeHighlightColors.copy(fallback = baseInput.scheme.onSurface),
            namedColors = emptyMap(),
        )
    },
    surfaceCompiler = ::compileM3eSurfaces,
    previewCard = { baseInput -> M3ePreviewCard(baseInput.scheme, baseInput.isDark) },
)
