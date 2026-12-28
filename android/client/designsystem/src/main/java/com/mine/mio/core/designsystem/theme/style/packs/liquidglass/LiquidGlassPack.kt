package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ControlSkin
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.DefaultColorTransitionMs
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.GroupCardVariant
import com.mine.mio.core.designsystem.theme.style.MioControlTheme
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleShapes
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PreferenceSuspensions
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StylePackTokens
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.style.toStyleShapeTokens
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

private val LiquidGlassShapes = MioStyleShapes(
    xsCorner = LiquidGlassXsCorner,
    smallCorner = LiquidGlassSmallCorner,
    mediumCorner = LiquidGlassMediumCorner,
    largeCorner = LiquidGlassLargeCorner,
    groupOuterCorner = LiquidGlassGroupOuterCorner,
    groupInnerCorner = LiquidGlassGroupInnerCorner,
    groupItemSpacing = LiquidGlassGroupItemSpacing,
    bubbleTailCorner = LiquidGlassBubbleTailCorner,
    groupCardVariant = GroupCardVariant.SingleHairlineInset,
    cornerCurve = CornerCurve.Squircle,
)

private val LiquidGlassTokens = StylePackTokens(
    shapes = LiquidGlassShapes.toStyleShapeTokens(),
    geometry = LiquidGlassShapes,
    borders = MioStyleBorders(hairline = LiquidGlassHairline),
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

val LiquidGlassPack: StylePack = StylePack(
    id = EffectSettings.LIQUID_GLASS_STYLE_KIT_ID,
    label = "液态玻璃",
    description = "无色水晶折射悬浮栏、超椭圆连续圆角与 0.5dp 发丝分组",
    tuningSchema = LiquidGlassTuningSchema,
    suspensions = PreferenceSuspensions.None,
    tokens = LiquidGlassTokens,
    controlTheme = MioControlTheme(
        skin = ControlSkin.LiquidCrystal,
        accentIndicatorDot = false,
        pressFlipsToInset = false,
        flattenGroupedCards = false,
        fieldUsesInsetWell = false,
    ),
    chromeBlurTarget = ChromeBlurTarget.LiveContent,
    controlRenderer = LiquidGlassControlRenderer,
    chromeRenderer = FloatingPageChromeRenderer,
    paletteTransform = ::transformLiquidGlassPalette,
    surfaceCompiler = ::compileLiquidGlassSurfaces,
    previewCard = { palette, isDark -> LiquidGlassPreviewCard(palette, isDark) },
)
