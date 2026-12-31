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

private const val M3eFieldReadOnlyBorderAlpha = 0.55f

private fun tonalSlot(slot: SchemeColorSlot, elevationDp: Float = 0f): SurfaceSpec = SurfaceSpec(
    fill = FillSpec.Solid(ColorSpec.Scheme(slot), alpha = 1f),
    elevationDp = elevationDp,
)

private fun buildM3eCompiledSurface(isDark: Boolean): CompiledSurfacePack {
    val pageCanvasSlot = if (isDark) SchemeColorSlot.Surface else SchemeColorSlot.SurfaceContainerLow
    val cardSlot = if (isDark) SchemeColorSlot.SurfaceContainer else SchemeColorSlot.SurfaceContainerLowest
    val insetSlot = if (isDark) SchemeColorSlot.SurfaceContainerLowest else SchemeColorSlot.SurfaceContainer
    val dialogSlot = if (isDark) SchemeColorSlot.SurfaceContainerHighest else SchemeColorSlot.SurfaceContainerHigh
    val dialogInsetSlot = if (isDark) SchemeColorSlot.SurfaceContainerLow else SchemeColorSlot.SurfaceContainer
    val controlRaisedSlot = if (isDark) SchemeColorSlot.SurfaceContainerHigh else SchemeColorSlot.SurfaceContainerLowest
    val controlInsetSlot = if (isDark) SchemeColorSlot.SurfaceContainerLowest else SchemeColorSlot.SurfaceContainer
    val assistantBubbleSlot = if (isDark) SchemeColorSlot.SurfaceContainerHigh else SchemeColorSlot.SurfaceContainerLowest
    val composerSlot = if (isDark) SchemeColorSlot.SurfaceContainerHighest else SchemeColorSlot.SurfaceContainerLowest
    val contentBlockSlot = if (isDark) SchemeColorSlot.SurfaceContainerLow else SchemeColorSlot.SurfaceContainer
    val bottomBarSlot = if (isDark) SchemeColorSlot.SurfaceContainerHighest else SchemeColorSlot.SurfaceContainerHigh

    val specPack = SurfaceSpecPack(
        mapOf(
            SurfaceSlot.AssistantBubble to tonalSlot(assistantBubbleSlot),
            SurfaceSlot.UserBubble to tonalSlot(SchemeColorSlot.PrimaryContainer),
            SurfaceSlot.Composer to tonalSlot(composerSlot),
            SurfaceSlot.Thinking to tonalSlot(SchemeColorSlot.SurfaceContainer),
            SurfaceSlot.Summary to tonalSlot(contentBlockSlot),
            SurfaceSlot.CodeBlock to tonalSlot(SchemeColorSlot.SurfaceContainer),
            SurfaceSlot.Details to tonalSlot(contentBlockSlot),
            SurfaceSlot.ImageBlock to tonalSlot(contentBlockSlot),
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
            SurfaceSlot.BottomBar to tonalSlot(bottomBarSlot, SurfaceElevation.FloatingBar.dp),
            SurfaceSlot.FoldedBox to tonalSlot(SchemeColorSlot.SurfaceContainerHigh),
            SurfaceSlot.FoldedBoxDialog to tonalSlot(SchemeColorSlot.SurfaceContainerHigh),
            SurfaceSlot.Pill to tonalSlot(SchemeColorSlot.SurfaceContainerHigh),
            SurfaceSlot.Card to tonalSlot(cardSlot),
            SurfaceSlot.CardSelected to tonalSlot(SchemeColorSlot.SecondaryContainer),
            SurfaceSlot.ControlRaised to tonalSlot(controlRaisedSlot),
            SurfaceSlot.ControlInset to tonalSlot(controlInsetSlot),
            SurfaceSlot.DialogSurface to tonalSlot(dialogSlot),
            SurfaceSlot.DialogInset to tonalSlot(dialogInsetSlot),
            SurfaceSlot.Badge to tonalSlot(SchemeColorSlot.TertiaryContainer),
        ),
    )

    return CompiledSurfacePack(
        glassAllowedSlots = specPack,
        opaqueFallbackSlots = specPack,
        semantics = CompiledSurfaceSemantics(
            supportsGlass = false,
            usesChromaticNavLens = false,
            staticBackdropBlurDp = 0f,
            pageCanvasColor = ColorSpec.Scheme(pageCanvasSlot),
            cardContainerColor = ColorSpec.Scheme(cardSlot),
            insetContainerColor = ColorSpec.Scheme(insetSlot),
            dialogContainerColor = ColorSpec.Scheme(dialogSlot),
            dividerColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
            badgeContentColor = ColorSpec.Scheme(SchemeColorSlot.OnTertiaryContainer),
            etchedDividerDark = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
            etchedDividerLight = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
            selectedCardContentColor = ColorSpec.Scheme(SchemeColorSlot.OnSecondaryContainer),
            fieldContainerColor = ColorSpec.Scheme(cardSlot),
            fieldBorderColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
            fieldFocusedBorderColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
            fieldReadOnlyBorderColor = ColorSpec.WithAlpha(
                ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
                M3eFieldReadOnlyBorderAlpha,
            ),
            userBubbleNeutralOnSurface = false,
        ),
    )
}

private val M3eLightCompiledSurface: CompiledSurfacePack = buildM3eCompiledSurface(isDark = false)
private val M3eDarkCompiledSurface: CompiledSurfacePack = buildM3eCompiledSurface(isDark = true)

internal fun compileM3eSurfaces(
    @Suppress("UNUSED_PARAMETER") colors: ResolvedStyleColors,
    isDark: Boolean,
    @Suppress("UNUSED_PARAMETER") tuning: Map<String, StyleTuningValue>,
    @Suppress("UNUSED_PARAMETER") allowGlass: Boolean,
): CompiledSurfacePack = if (isDark) M3eDarkCompiledSurface else M3eLightCompiledSurface
