package com.mine.mio.core.designsystem.theme.style.packs.original

import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.EffectSpec
import com.mine.mio.core.designsystem.theme.style.ExtendColorSlot
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.StrokeSpec
import com.mine.mio.core.designsystem.theme.style.StyleSettingSections
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceElevation
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.floatTuning
import com.mine.mio.core.designsystem.theme.style.grainEffectList
import com.mine.mio.core.designsystem.theme.style.hairlineStroke
import com.mine.mio.core.designsystem.theme.style.snackbarSurfaceSpec
import com.mine.mio.core.designsystem.theme.style.standardAvatarSurgeParam
import com.mine.mio.core.designsystem.theme.style.standardMessageAnimationParam
import com.mine.mio.core.designsystem.theme.style.standardMessageBubbleParam
import com.mine.mio.core.designsystem.theme.style.standardScrollBounceParam
import com.mine.mio.core.model.StyleTuningValue
import kotlin.math.roundToInt

internal const val OriginalKeySurfaceOpacity = "surface_opacity"
internal const val OriginalKeySurfaceBlur = "surface_blur"
internal const val OriginalKeyBorderStrength = "border_strength"

private const val DefaultSurfaceOpacity = 0.60f
private const val DefaultSurfaceBlur = 16f
private const val DefaultBorderStrength = 1.0f
private const val DefaultFallbackGrainAlpha = 0.2f
private const val ComposerBlurRatio = 0.75f
private const val MinBlurDp = 4f
private const val DialogInsetStrokeWidth = 1f
private const val DialogInsetStrokeAlpha = 0.45f
private const val BadgeFillAlpha = 0.12f
private const val OriginalReadOnlyBorderAlpha = 0.6f

/** Mio 原风（唯一毛玻璃基调）声明式光学微调与自治行为设置表。 */
val OriginalTuningSchema: StyleTuningSchema = StyleTuningSchema(
    listOf(
        StyleTuningParam.FloatRange(
            key = OriginalKeySurfaceOpacity,
            label = "表面不透明度",
            description = "调节毛玻璃叠加底色浓度",
            min = 0.45f,
            max = 1.0f,
            step = 0.05f,
            defaultValue = DefaultSurfaceOpacity,
            section = StyleSettingSections.SURFACE,
        ),
        StyleTuningParam.FloatRange(
            key = OriginalKeySurfaceBlur,
            label = "模糊半径",
            description = "调节毛玻璃背景虚化强度",
            min = 4f,
            max = 32f,
            step = 2f,
            defaultValue = DefaultSurfaceBlur,
            unit = "dp",
            section = StyleSettingSections.SURFACE,
        ),
        StyleTuningParam.FloatRange(
            key = OriginalKeyBorderStrength,
            label = "描边强度",
            description = "调节发丝边框的可见度",
            min = 0f,
            max = 1.0f,
            step = 0.05f,
            defaultValue = DefaultBorderStrength,
            section = StyleSettingSections.SURFACE,
        ),
        standardMessageBubbleParam(),
        standardAvatarSurgeParam(),
        standardMessageAnimationParam(),
        standardScrollBounceParam(),
    ),
)

internal fun compileOriginalSurfaces(
    @Suppress("UNUSED_PARAMETER") colors: ResolvedStyleColors,
    isDark: Boolean,
    tuning: Map<String, StyleTuningValue>,
    allowGlass: Boolean,
): CompiledSurfacePack {
    val opacity = tuning.floatTuning(OriginalKeySurfaceOpacity, DefaultSurfaceOpacity).coerceIn(0.45f, 1.0f)
    val blurDp = tuning.floatTuning(OriginalKeySurfaceBlur, DefaultSurfaceBlur).coerceIn(MinBlurDp, 32f)
    val borderStrength = tuning.floatTuning(OriginalKeyBorderStrength, DefaultBorderStrength).coerceIn(0f, 1.0f)

    val pageCanvasSlot = if (isDark) SchemeColorSlot.Surface else SchemeColorSlot.SurfaceContainer
    val cardSlot = if (isDark) SchemeColorSlot.SurfaceContainer else SchemeColorSlot.SurfaceBright
    val insetSlot = if (isDark) SchemeColorSlot.SurfaceContainerLowest else SchemeColorSlot.SurfaceContainerHigh
    val dialogSlot = SchemeColorSlot.SurfaceContainerHigh

    val opaquePack = buildOriginalSlotPack(
        isDark = isDark,
        opacity = opacity,
        blurDp = blurDp,
        borderStrength = borderStrength,
        emitGlass = false,
    )
    val glassPack = if (allowGlass) {
        buildOriginalSlotPack(
            isDark = isDark,
            opacity = opacity,
            blurDp = blurDp,
            borderStrength = borderStrength,
            emitGlass = true,
        )
    } else {
        opaquePack
    }

    return CompiledSurfacePack(
        glassAllowedSlots = glassPack,
        opaqueFallbackSlots = opaquePack,
        semantics = CompiledSurfaceSemantics(
            supportsGlass = true,
            usesChromaticNavLens = false,
            staticBackdropBlurDp = blurDp,
            pageCanvasColor = ColorSpec.Scheme(pageCanvasSlot),
            cardContainerColor = ColorSpec.Scheme(cardSlot),
            insetContainerColor = ColorSpec.Scheme(insetSlot),
            dialogContainerColor = ColorSpec.Scheme(dialogSlot),
            dividerColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
            badgeContentColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
            etchedDividerDark = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
            etchedDividerLight = ColorSpec.Scheme(SchemeColorSlot.SurfaceBright),
            selectedCardContentColor = ColorSpec.Scheme(SchemeColorSlot.OnPrimaryContainer),
            fieldContainerColor = ColorSpec.Absolute(0x00000000L),
            fieldBorderColor = ColorSpec.Scheme(SchemeColorSlot.Outline),
            fieldFocusedBorderColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
            fieldReadOnlyBorderColor = ColorSpec.WithAlpha(
                ColorSpec.Scheme(SchemeColorSlot.Outline),
                OriginalReadOnlyBorderAlpha,
            ),
            userBubbleNeutralOnSurface = false,
        ),
    )
}

private fun buildOriginalSlotPack(
    isDark: Boolean,
    opacity: Float,
    blurDp: Float,
    borderStrength: Float,
    emitGlass: Boolean,
): SurfaceSpecPack {
    val blockBlur = blurDp.coerceAtLeast(MinBlurDp)
    val compactBlur = (blockBlur * ComposerBlurRatio).roundToInt().coerceAtLeast(MinBlurDp.toInt()).toFloat()
    val assistantBubbleSlot = if (isDark) SchemeColorSlot.SurfaceContainer else SchemeColorSlot.SurfaceContainerHigh
    val composerSlot = if (isDark) SchemeColorSlot.SurfaceContainerHigh else SchemeColorSlot.SurfaceContainerLow
    val bottomBarSlot = if (isDark) SchemeColorSlot.SurfaceContainerHigh else SchemeColorSlot.SurfaceContainer
    val cardSlot = if (isDark) SchemeColorSlot.SurfaceContainer else SchemeColorSlot.SurfaceBright
    val controlInsetSlot = if (isDark) SchemeColorSlot.SurfaceContainerLowest else SchemeColorSlot.SurfaceContainerHigh
    val dialogInsetSlot = if (isDark) SchemeColorSlot.SurfaceContainerLowest else SchemeColorSlot.SurfaceContainer

    fun translucentSlot(tint: ColorSpec, slotBlur: Float = blockBlur): SurfaceSpec = if (emitGlass) {
        SurfaceSpec(
            fill = FillSpec.None,
            effects = listOf(EffectSpec.Glass(blurDp = slotBlur, tint = tint, tintAlpha = opacity)),
            stroke = hairlineStroke(borderStrength),
        )
    } else {
        SurfaceSpec(
            fill = FillSpec.Solid(
                color = ColorSpec.Blend(ColorSpec.Scheme(SchemeColorSlot.Background), tint, opacity),
                alpha = 1f,
            ),
            effects = grainEffectList(DefaultFallbackGrainAlpha),
            stroke = hairlineStroke(borderStrength),
        )
    }

    return SurfaceSpecPack(
        mapOf(
            SurfaceSlot.AssistantBubble to translucentSlot(ColorSpec.Scheme(assistantBubbleSlot)),
            SurfaceSlot.UserBubble to translucentSlot(ColorSpec.Scheme(SchemeColorSlot.PrimaryContainer)),
            SurfaceSlot.Composer to translucentSlot(ColorSpec.Scheme(composerSlot), compactBlur),
            SurfaceSlot.Thinking to translucentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
            SurfaceSlot.Summary to translucentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow)),
            SurfaceSlot.CodeBlock to translucentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
            SurfaceSlot.Details to translucentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
            SurfaceSlot.ImageBlock to translucentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
            SurfaceSlot.SnackbarSuccess to snackbarSurfaceSpec(
                bg = ColorSpec.Extend(ExtendColorSlot.Green1),
                border = ColorSpec.Extend(ExtendColorSlot.Green2),
                opacity = 1f,
                grainAlpha = DefaultFallbackGrainAlpha,
                borderOpacity = borderStrength,
                elevationDp = SurfaceElevation.Raised.dp,
            ),
            SurfaceSlot.SnackbarError to snackbarSurfaceSpec(
                bg = ColorSpec.Extend(ExtendColorSlot.Red1),
                border = ColorSpec.Extend(ExtendColorSlot.Red2),
                opacity = 1f,
                grainAlpha = DefaultFallbackGrainAlpha,
                borderOpacity = borderStrength,
                elevationDp = SurfaceElevation.Raised.dp,
            ),
            SurfaceSlot.BottomBar to SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.Scheme(bottomBarSlot), alpha = 1f),
                effects = grainEffectList(DefaultFallbackGrainAlpha),
                stroke = hairlineStroke(borderStrength),
                elevationDp = SurfaceElevation.FloatingBar.dp,
            ),
            SurfaceSlot.FoldedBox to translucentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
            SurfaceSlot.FoldedBoxDialog to SurfaceSpec(
                fill = FillSpec.Solid(
                    color = ColorSpec.Blend(
                        ColorSpec.Scheme(SchemeColorSlot.Background),
                        ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
                        opacity,
                    ),
                    alpha = 1f,
                ),
                effects = grainEffectList(DefaultFallbackGrainAlpha),
                stroke = hairlineStroke(borderStrength),
            ),
            SurfaceSlot.Pill to translucentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), compactBlur),
            SurfaceSlot.Card to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(cardSlot))),
            SurfaceSlot.CardSelected to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.PrimaryContainer))),
            SurfaceSlot.ControlRaised to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(cardSlot))),
            SurfaceSlot.ControlInset to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(controlInsetSlot))),
            SurfaceSlot.DialogSurface to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh))),
            SurfaceSlot.DialogInset to SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.Scheme(dialogInsetSlot)),
                stroke = StrokeSpec(DialogInsetStrokeWidth, ColorSpec.Scheme(SchemeColorSlot.OutlineVariant), DialogInsetStrokeAlpha),
            ),
            SurfaceSlot.Badge to SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.Primary), alpha = BadgeFillAlpha),
            ),
        ),
    )
}
