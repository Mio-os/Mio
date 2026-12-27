package com.mine.mio.core.designsystem.theme.style.packs.original

import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.MaterialControlRenderer
import com.mine.mio.core.designsystem.theme.style.MioPageChrome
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

private val OriginalSlotTopology: Map<SurfaceSlot, SurfaceSlotTopology> = mapOf(
    SurfaceSlot.AssistantBubble to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.UserBubble to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.Composer to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.Thinking to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.Summary to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.CodeBlock to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.Details to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.ImageBlock to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.SnackbarSuccess to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.SnackbarError to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.BottomBar to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.FoldedBox to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.FoldedBoxDialog to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.Pill to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.Card to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.CardSelected to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlRaised to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlInset to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogSurface to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogInset to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.Badge to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
)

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

private val OriginalSurfaceKinds = listOf(
    SurfaceBaseKind.Solid,
    SurfaceBaseKind.Grain,
    SurfaceBaseKind.Glass,
)

val MioOriginalPack: MioStyleKit = MioStyleKit(
    id = EffectSettings.DEFAULT_STYLE_KIT_ID,
    label = "Mio 原风",
    description = "透明悬浮大标题、纯背景毛玻璃与拼合圆角分组",
    pageChrome = MioPageChrome.Floating,
    shapes = OriginalShapes,
    surfaceCapabilities = MioStyleSurfaceCapabilities(
        defaultPresetId = SurfacePackRecipes.ID_GLASS,
        supportedKinds = OriginalSurfaceKinds,
    ),
    slotTopology = OriginalSlotTopology,
    chromeBlurTarget = ChromeBlurTarget.BackgroundOnly,
    controlRenderer = MaterialControlRenderer,
    chromeRenderer = FloatingPageChromeRenderer,
)
