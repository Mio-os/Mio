package com.mine.mio.core.designsystem.theme.style.packs.original

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.EffectSettings

private val OriginalSmallCorner = 8.dp
private val OriginalLargeCorner = 16.dp

private val OriginalShapes = StyleShapeTokens.fromGeometry(
    smallCorner = OriginalSmallCorner,
    mediumCorner = Dimens.editorFieldCorner,
    largeCorner = OriginalLargeCorner,
    groupOuterCorner = Dimens.cardGroupCorner,
    groupInnerCorner = Dimens.cardGroupInnerCorner,
    groupItemSpacing = Dimens.cardGroupItemSpacing,
)

private val OriginalTokens = StylePackTokens(
    shapes = OriginalShapes,
    typography = StyleTypographyTokens(
        fontFamily = FontFamily.SansSerif,
        useExpressiveTypography = false,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Smooth,
        pressFeedback = PressFeedback.Scale(),
        colorTransitionMs = DefaultColorTransitionMs,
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
