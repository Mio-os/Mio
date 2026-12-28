package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.CanvasThemeMode
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ClassicPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.ControlSkin
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.GroupCardVariant
import com.mine.mio.core.designsystem.theme.style.MioControlTheme
import com.mine.mio.core.designsystem.theme.style.MioPageChrome
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleShapes
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MioStyleSurfaceCapabilities
import com.mine.mio.core.designsystem.theme.style.SurfaceElevation
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSlotTopology
import com.mine.mio.core.designsystem.theme.style.SurfaceTranslucency
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipes

private val NeumorphismSlotTopology: Map<SurfaceSlot, SurfaceSlotTopology> = mapOf(
    SurfaceSlot.AssistantBubble to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.UserBubble to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.Composer to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Thinking to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Summary to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.CodeBlock to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Details to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.ImageBlock to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.SnackbarSuccess to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.SnackbarError to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.BottomBar to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.FoldedBox to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.FoldedBoxDialog to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.Pill to SurfaceSlotTopology(SurfaceElevation.Pill, SurfaceTranslucency.Opaque),
    SurfaceSlot.Card to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.CardSelected to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlRaised to SurfaceSlotTopology(SurfaceElevation.Pill, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlInset to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogSurface to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogInset to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Badge to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
)

private val NeumorphismXsCorner = 10.dp
private val NeumorphismSmallCorner = 12.dp
private val NeumorphismMediumCorner = 15.dp
private val NeumorphismLargeCorner = 18.dp
private val NeumorphismGroupOuterCorner = 18.dp
private val NeumorphismGroupInnerCorner = 14.dp
private val NeumorphismGroupItemSpacing = 12.dp
private val NeumorphismBubbleTailCorner = 11.dp
private val NeumorphismPageSideInset = 16.dp

private val NeumorphismShapes = MioStyleShapes(
    xsCorner = NeumorphismXsCorner,
    smallCorner = NeumorphismSmallCorner,
    mediumCorner = NeumorphismMediumCorner,
    largeCorner = NeumorphismLargeCorner,
    groupOuterCorner = NeumorphismGroupOuterCorner,
    groupInnerCorner = NeumorphismGroupInnerCorner,
    groupItemSpacing = NeumorphismGroupItemSpacing,
    bubbleTailCorner = NeumorphismBubbleTailCorner,
    groupCardVariant = GroupCardVariant.SingleEtched,
    cornerCurve = CornerCurve.Circular,
)

val NeumorphismPack: MioStyleKit = MioStyleKit(
    id = EffectSettings.NEUMORPHISM_STYLE_KIT_ID,
    label = "纯新拟态",
    description = "同色一体哑光母板、双影微浮雕、2dp 蚀刻缝与柔和尾角",
    pageChrome = MioPageChrome.Classic,
    shapes = NeumorphismShapes,
    spacing = MioStyleSpacing(pageSideInset = NeumorphismPageSideInset),
    canvasThemeMode = CanvasThemeMode.MonolithBase,
    controlTheme = MioControlTheme(
        skin = ControlSkin.TactileMonolith,
        accentIndicatorDot = true,
        pressFlipsToInset = true,
        flattenGroupedCards = true,
        fieldUsesInsetWell = true,
    ),
    surfaceCapabilities = MioStyleSurfaceCapabilities(
        defaultPresetId = SurfacePackRecipes.ID_NEUMORPHISM,
        supportedKinds = listOf(SurfaceBaseKind.Monolith),
    ),
    slotTopology = NeumorphismSlotTopology,
    chromeBlurTarget = ChromeBlurTarget.None,
    controlRenderer = NeumorphismControlRenderer,
    chromeRenderer = ClassicPageChromeRenderer,
)
