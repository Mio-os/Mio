package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.GroupCardVariant
import com.mine.mio.core.designsystem.theme.style.MioStyleShapes
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.ResolvedPackPalette
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.style.toStyleShapeTokens
import com.mine.mio.core.model.EffectSettings

private val M3eXsCorner = 8.dp
private val M3eSmallCorner = 12.dp
private val M3eMediumCorner = 16.dp
private val M3eLargeCorner = 24.dp
private val M3eGroupOuterCorner = 24.dp
private val M3eGroupInnerCorner = 4.dp
private val M3eGroupItemSpacing = 2.dp
private val M3eBubbleTailCorner = 8.dp

private val M3eShapes = MioStyleShapes(
    xsCorner = M3eXsCorner,
    smallCorner = M3eSmallCorner,
    mediumCorner = M3eMediumCorner,
    largeCorner = M3eLargeCorner,
    groupOuterCorner = M3eGroupOuterCorner,
    groupInnerCorner = M3eGroupInnerCorner,
    groupItemSpacing = M3eGroupItemSpacing,
    bubbleTailCorner = M3eBubbleTailCorner,
    groupCardVariant = GroupCardVariant.Split,
    cornerCurve = CornerCurve.Circular,
)

private val M3eTokens = StylePackTokens(
    shapes = M3eShapes.toStyleShapeTokens(),
    geometry = M3eShapes,
    typography = StyleTypographyTokens(
        fontFamily = FontFamily.SansSerif,
        useExpressiveTypography = true,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Expressive,
        pressFeedback = PressFeedback.Scale,
        colorTransitionMs = DefaultColorTransitionMs,
    ),
)

val M3ePack: StylePack = StylePack(
    id = EffectSettings.M3E_STYLE_KIT_ID,
    label = "Material 3 Expressive",
    description = "Google 原生弹性物理、按压形态变形、强调排版与明快色调层级",
    tuningSchema = StyleTuningSchema.Empty,
    suspensions = PreferenceSuspensions.None,
    tokens = M3eTokens,
    chromeBlurTarget = ChromeBlurTarget.None,
    controlRenderer = M3eControlRenderer,
    chromeRenderer = M3ePageChromeRenderer,
    paletteTransform = { baseScheme, extendColors, _, _ ->
        ResolvedPackPalette(colorScheme = baseScheme, extendColors = extendColors)
    },
    surfaceCompiler = ::compileM3eSurfaces,
    previewCard = { palette, isDark -> M3ePreviewCard(palette, isDark) },
)
