package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.CanvasThemeMode
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ControlSkin
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.GroupCardVariant
import com.mine.mio.core.designsystem.theme.style.MioControlTheme
import com.mine.mio.core.designsystem.theme.style.MioPageChrome
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleShapes
import com.mine.mio.core.designsystem.theme.style.MioStyleSurfaceCapabilities
import com.mine.mio.core.designsystem.theme.style.SurfaceElevation
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSlotTopology
import com.mine.mio.core.designsystem.theme.style.SurfaceTranslucency
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipes

private val LiquidGlassHairline = 0.5.dp

private val LiquidGlassSlotTopology: Map<SurfaceSlot, SurfaceSlotTopology> = mapOf(
    SurfaceSlot.AssistantBubble to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.UserBubble to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.Composer to SurfaceSlotTopology(SurfaceElevation.Pill, SurfaceTranslucency.Full),
    SurfaceSlot.Thinking to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Summary to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.CodeBlock to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Details to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.ImageBlock to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.SnackbarSuccess to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.SnackbarError to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.BottomBar to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Full),
    SurfaceSlot.FoldedBox to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.FoldedBoxDialog to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.Pill to SurfaceSlotTopology(SurfaceElevation.Pill, SurfaceTranslucency.Full),
    SurfaceSlot.Card to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.CardSelected to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlRaised to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlInset to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogSurface to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogInset to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.Badge to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
)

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

private val LiquidGlassSurfaceKinds = listOf(
    SurfaceBaseKind.LiquidGlass,
    SurfaceBaseKind.Glass,
    SurfaceBaseKind.Solid,
)

val LiquidGlassPack: MioStyleKit = MioStyleKit(
    id = EffectSettings.LIQUID_GLASS_STYLE_KIT_ID,
    label = "液态玻璃",
    description = "无色水晶折射悬浮栏、超椭圆连续圆角与 0.5dp 发丝分组",
    pageChrome = MioPageChrome.Floating,
    shapes = LiquidGlassShapes,
    borders = MioStyleBorders(hairline = LiquidGlassHairline),
    canvasThemeMode = CanvasThemeMode.LiquidGlassOled,
    controlTheme = MioControlTheme(
        skin = ControlSkin.LiquidCrystal,
        accentIndicatorDot = false,
        pressFlipsToInset = false,
        flattenGroupedCards = false,
        fieldUsesInsetWell = false,
    ),
    surfaceCapabilities = MioStyleSurfaceCapabilities(
        defaultPresetId = SurfacePackRecipes.ID_LIQUID_GLASS,
        supportedKinds = LiquidGlassSurfaceKinds,
    ),
    slotTopology = LiquidGlassSlotTopology,
    chromeBlurTarget = ChromeBlurTarget.LiveContent,
    controlRenderer = LiquidGlassControlRenderer,
    chromeRenderer = FloatingPageChromeRenderer,
)
