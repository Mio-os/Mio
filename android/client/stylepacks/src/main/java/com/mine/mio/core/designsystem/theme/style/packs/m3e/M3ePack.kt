package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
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
    typography = StyleTypographyTokens(
        fontFamily = FontFamily.SansSerif,
        useExpressiveTypography = true,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Expressive,
        pressFeedback = PressFeedback.Scale(),
        colorTransitionMs = DefaultColorTransitionMs,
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
