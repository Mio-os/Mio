package com.mine.mio.core.designsystem.theme.style.packs.original

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.MaterialControlRenderer
import com.mine.mio.core.designsystem.theme.style.MioStyleShapes
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.ResolvedPackPalette
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.style.toStyleShapeTokens
import com.mine.mio.core.model.EffectSettings

private val OriginalSmallCorner = 8.dp
private val OriginalLargeCorner = 16.dp

private val OriginalShapes = MioStyleShapes(
    smallCorner = OriginalSmallCorner,
    mediumCorner = Dimens.editorFieldCorner,
    largeCorner = OriginalLargeCorner,
    groupOuterCorner = Dimens.cardGroupCorner,
    groupInnerCorner = Dimens.cardGroupInnerCorner,
    groupItemSpacing = Dimens.cardGroupItemSpacing,
)

private val OriginalTokens = StylePackTokens(
    shapes = OriginalShapes.toStyleShapeTokens(),
    geometry = OriginalShapes,
    typography = StyleTypographyTokens(
        fontFamily = FontFamily.SansSerif,
        useExpressiveTypography = false,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Smooth,
        pressFeedback = PressFeedback.Scale,
        colorTransitionMs = DefaultColorTransitionMs,
    ),
)

val MioOriginalPack: StylePack = StylePack(
    id = EffectSettings.DEFAULT_STYLE_KIT_ID,
    label = "Mio 原风",
    description = "透明悬浮大标题、纯背景毛玻璃与拼合圆角分组",
    tuningSchema = OriginalTuningSchema,
    suspensions = PreferenceSuspensions.None,
    tokens = OriginalTokens,
    chromeBlurTarget = ChromeBlurTarget.BackgroundOnly,
    controlRenderer = MaterialControlRenderer,
    chromeRenderer = FloatingPageChromeRenderer,
    paletteTransform = { baseScheme, extendColors, _, _ ->
        ResolvedPackPalette(colorScheme = baseScheme, extendColors = extendColors)
    },
    surfaceCompiler = ::compileOriginalSurfaces,
    previewCard = { palette, isDark -> OriginalPreviewCard(palette, isDark) },
)
