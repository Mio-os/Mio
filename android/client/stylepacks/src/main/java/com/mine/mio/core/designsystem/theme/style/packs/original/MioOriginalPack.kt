package com.mine.mio.core.designsystem.theme.style.packs.original

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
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
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.EffectSettings

private val OriginalSmallCorner = 8.dp
private val OriginalLargeCorner = 16.dp
private val OriginalBubbleTailCorner = 6.dp

private val OriginalShapes = StyleShapeTokens.fromGeometry(
    xsCorner = Dimens.radiusXs,
    smallCorner = OriginalSmallCorner,
    mediumCorner = Dimens.editorFieldCorner,
    largeCorner = OriginalLargeCorner,
    groupOuterCorner = Dimens.cardGroupCorner,
    groupInnerCorner = Dimens.cardGroupInnerCorner,
    groupItemSpacing = Dimens.cardGroupItemSpacing,
    bubbleTailCorner = OriginalBubbleTailCorner,
    cornerCurve = CornerCurve.Circular,
)

private val OriginalTokens = StylePackTokens(
    shapes = OriginalShapes,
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
    id = EffectSettings.DEFAULT_STYLE_KIT_ID,
    label = "Mio 原风",
    description = "透明悬浮大标题、纯背景毛玻璃与拼合圆角分组",
    colorPolicy = ColorPolicy.Full,
    tuningSchema = OriginalTuningSchema,
    suspensions = PreferenceSuspensions.None,
    tokens = OriginalTokens,
    chromeBlurTarget = ChromeBlurTarget.BackgroundOnly,
    controlRenderer = OriginalControlRenderer,
    chromeRenderer = FloatingPageChromeRenderer,
    resolveColors = { baseInput, _ ->
        ResolvedStyleColors(
            colorScheme = baseInput.scheme,
            textColors = textColors(baseInput.scheme, baseInput.extendColors),
            extendColors = baseInput.extendColors,
            codeHighlightColors = baseInput.codeHighlightColors.copy(fallback = baseInput.scheme.onSurface),
            namedColors = emptyMap(),
        )
    },
    surfaceCompiler = ::compileOriginalSurfaces,
    previewCard = { baseInput -> OriginalPreviewCard(baseInput.scheme, baseInput.isDark) },
)
