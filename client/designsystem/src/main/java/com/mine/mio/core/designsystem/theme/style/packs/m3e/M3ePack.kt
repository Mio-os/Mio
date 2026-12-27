package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.GroupCardVariant
import com.mine.mio.core.designsystem.theme.style.MioMotionMode
import com.mine.mio.core.designsystem.theme.style.MioPageChrome
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleShapes
import com.mine.mio.core.designsystem.theme.style.MioStyleSurfaceCapabilities
import com.mine.mio.core.designsystem.theme.style.MioTypographyMode
import com.mine.mio.core.designsystem.theme.style.SurfaceElevation
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSlotTopology
import com.mine.mio.core.designsystem.theme.style.SurfaceTranslucency
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipes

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

private val M3eSlotTopology: Map<SurfaceSlot, SurfaceSlotTopology> =
    SurfaceSlot.entries.associateWith { slot ->
        val elevation = when (slot) {
            SurfaceSlot.BottomBar -> SurfaceElevation.FloatingBar
            SurfaceSlot.SnackbarSuccess, SurfaceSlot.SnackbarError -> SurfaceElevation.Raised
            else -> SurfaceElevation.None
        }
        SurfaceSlotTopology(
            elevation = elevation,
            translucency = SurfaceTranslucency.Opaque,
        )
    }

private val M3eSurfaceKinds = listOf(
    SurfaceBaseKind.Tonal,
    SurfaceBaseKind.Solid,
)

val M3ePack: MioStyleKit = MioStyleKit(
    id = EffectSettings.M3E_STYLE_KIT_ID,
    label = "Material 3 Expressive",
    description = "Google 原生弹性物理、按压形态变形、强调排版与明快色调层级",
    pageChrome = MioPageChrome.Expressive,
    chromeBlurTarget = ChromeBlurTarget.None,
    motionMode = MioMotionMode.Expressive,
    typographyMode = MioTypographyMode.Expressive,
    shapes = M3eShapes,
    surfaceCapabilities = MioStyleSurfaceCapabilities(
        defaultPresetId = SurfacePackRecipes.ID_TONAL,
        supportedKinds = M3eSurfaceKinds,
    ),
    slotTopology = M3eSlotTopology,
    controlRenderer = M3eControlRenderer,
    chromeRenderer = M3ePageChromeRenderer,
)
