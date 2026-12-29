package com.mine.mio.core.designsystem.theme.style.packs.m3e

import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.ExtendColorSlot
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceElevation
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.snackbarSurfaceSpec
import com.mine.mio.core.model.StyleTuningValue

private fun tonalSlot(slot: SchemeColorSlot, elevationDp: Float = 0f): SurfaceSpec = SurfaceSpec(
    fill = FillSpec.Solid(ColorSpec.Scheme(slot), alpha = 1f),
    elevationDp = elevationDp,
)

private val M3eCompiledSpecPack: SurfaceSpecPack = SurfaceSpecPack(
    mapOf(
        SurfaceSlot.AssistantBubble to tonalSlot(SchemeColorSlot.SurfaceContainerHigh),
        SurfaceSlot.UserBubble to tonalSlot(SchemeColorSlot.PrimaryContainer),
        SurfaceSlot.Composer to tonalSlot(SchemeColorSlot.SurfaceContainerHighest),
        SurfaceSlot.Thinking to tonalSlot(SchemeColorSlot.SurfaceContainer),
        SurfaceSlot.Summary to tonalSlot(SchemeColorSlot.SurfaceContainerLow),
        SurfaceSlot.CodeBlock to tonalSlot(SchemeColorSlot.SurfaceContainer),
        SurfaceSlot.Details to tonalSlot(SchemeColorSlot.SurfaceContainerLow),
        SurfaceSlot.ImageBlock to tonalSlot(SchemeColorSlot.SurfaceContainerLow),
        SurfaceSlot.SnackbarSuccess to snackbarSurfaceSpec(
            bg = ColorSpec.Extend(ExtendColorSlot.Green1),
            border = ColorSpec.Extend(ExtendColorSlot.Green2),
            opacity = 1f,
            borderOpacity = 0f,
            elevationDp = SurfaceElevation.Raised.dp,
        ),
        SurfaceSlot.SnackbarError to snackbarSurfaceSpec(
            bg = ColorSpec.Extend(ExtendColorSlot.Red1),
            border = ColorSpec.Extend(ExtendColorSlot.Red2),
            opacity = 1f,
            borderOpacity = 0f,
            elevationDp = SurfaceElevation.Raised.dp,
        ),
        SurfaceSlot.BottomBar to tonalSlot(SchemeColorSlot.SurfaceContainerHigh, SurfaceElevation.FloatingBar.dp),
        SurfaceSlot.FoldedBox to tonalSlot(SchemeColorSlot.SurfaceContainerHigh),
        SurfaceSlot.FoldedBoxDialog to tonalSlot(SchemeColorSlot.SurfaceContainerHigh),
        SurfaceSlot.Pill to tonalSlot(SchemeColorSlot.SurfaceContainerHigh),
        SurfaceSlot.Card to tonalSlot(SchemeColorSlot.SurfaceContainerLowest),
        SurfaceSlot.CardSelected to tonalSlot(SchemeColorSlot.SecondaryContainer),
        SurfaceSlot.ControlRaised to tonalSlot(SchemeColorSlot.SurfaceContainerLowest),
        SurfaceSlot.ControlInset to tonalSlot(SchemeColorSlot.SurfaceContainer),
        SurfaceSlot.DialogSurface to tonalSlot(SchemeColorSlot.SurfaceContainerHigh),
        SurfaceSlot.DialogInset to tonalSlot(SchemeColorSlot.SurfaceContainer),
        SurfaceSlot.Badge to tonalSlot(SchemeColorSlot.TertiaryContainer),
    ),
)

private val M3eCompiledSurface: CompiledSurfacePack = CompiledSurfacePack(
    glassAllowedSlots = M3eCompiledSpecPack,
    opaqueFallbackSlots = M3eCompiledSpecPack,
    semantics = CompiledSurfaceSemantics(
        supportsGlass = false,
        usesChromaticNavLens = false,
        staticBackdropBlurDp = 0f,
        pageCanvasColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow),
        cardContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLowest),
        insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer),
        dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
        dividerColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
        badgeContentColor = ColorSpec.Scheme(SchemeColorSlot.OnTertiaryContainer),
        etchedDividerDark = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
        etchedDividerLight = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
        userBubbleNeutralOnSurface = false,
    ),
)

internal fun compileM3eSurfaces(
    @Suppress("UNUSED_PARAMETER") colors: ResolvedStyleColors,
    @Suppress("UNUSED_PARAMETER") isDark: Boolean,
    @Suppress("UNUSED_PARAMETER") tuning: Map<String, StyleTuningValue>,
    @Suppress("UNUSED_PARAMETER") allowGlass: Boolean,
): CompiledSurfacePack = M3eCompiledSurface
