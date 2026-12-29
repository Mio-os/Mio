package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ClassicPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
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
    spacing = MioStyleSpacing(pageSideInset = NeumorphismPageSideInset),
    typography = StyleTypographyTokens(
        fontFamily = FontFamily.SansSerif,
        useExpressiveTypography = false,
    ),
    motion = StyleMotionTokens(
        paradigm = MotionParadigm.Smooth,
        pressFeedback = PressFeedback.FlipInset,
        colorTransitionMs = DefaultColorTransitionMs,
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
