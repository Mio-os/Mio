package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.ExtendColorSlot
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.ResolvedPackPalette
import com.mine.mio.core.designsystem.theme.style.RimStrokeSpec
import com.mine.mio.core.designsystem.theme.style.ShadowLayerSpec
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.clampPerceptualLuma
import com.mine.mio.core.designsystem.theme.style.floatTuning
import com.mine.mio.core.designsystem.theme.style.hairlineStroke
import com.mine.mio.core.designsystem.theme.style.mixSrgb
import com.mine.mio.core.designsystem.theme.style.perceptualLuma
import com.mine.mio.core.model.StyleTuningValue

internal const val NeumorphismKeyBevelStrength = "bevel_strength"

private const val DefaultBevelStrength = 1.0f
private const val BevelAlphaThreshold = 0.01f
private const val LightLumaMin = 0.88f
private const val LightLumaMax = 0.925f
private const val DarkLumaMin = 0.155f
private const val DarkLumaMax = 0.22f

private val MonolithDarkTintAnchor = Color(0xFF181A20)
private val MonolithRimDarkAnchor = Color(0xFF14161C)

internal object MonolithColorKeys {
    const val BASE = "neu.base"
    const val LIGHT_SHADOW = "neu.lightShadow"
    const val DARK_SHADOW = "neu.darkShadow"
    const val RIM_LIGHT = "neu.rimLight"
    const val RIM_DARK = "neu.rimDark"
    const val ETCH_DARK = "neu.etchDark"
    const val ETCH_LIGHT = "neu.etchLight"
}

@Immutable
data class MonolithColors(
    val base: Color,
    val baseLuma: Float,
    val lightShadow: Color,
    val darkShadow: Color,
    val rimLight: Color,
    val rimDark: Color,
    val etchDark: Color,
    val etchLight: Color,
)

/**
 * 纯新拟态自持母板色学派生器：任意主题/动态取色均钳位至安全浮雕明度区间（浅 L∈[0.88,0.925]，深 L∈[0.155,0.22]），零纯白/纯黑失真。
 */
fun deriveMonolithColors(
    surfaceHigh: Color,
    surfaceContainer: Color,
    isDark: Boolean,
): MonolithColors {
    val rawBase = if (isDark) surfaceHigh else mixSrgb(surfaceHigh, surfaceContainer, 0.35f)
    val base = if (isDark) {
        clampPerceptualLuma(rawBase, DarkLumaMin, DarkLumaMax)
    } else {
        clampPerceptualLuma(rawBase, LightLumaMin, LightLumaMax)
    }
    val luma = perceptualLuma(base)
    if (isDark) {
        val lightTint = mixSrgb(base, Color.White, 0.24f)
        val darkTint = mixSrgb(base, Color.Black, 0.78f)
        return MonolithColors(
            base = base,
            baseLuma = luma,
            lightShadow = lightTint.copy(alpha = 0.30f),
            darkShadow = darkTint.copy(alpha = 0.78f),
            rimLight = Color.White.copy(alpha = 0.085f),
            rimDark = Color.Black.copy(alpha = 0.38f),
            etchDark = Color.Black.copy(alpha = 0.48f),
            etchLight = Color.White.copy(alpha = 0.065f),
        )
    }
    val darkShadowBase = mixSrgb(base, MonolithDarkTintAnchor, 0.32f)
    val rimDarkBase = mixSrgb(base, MonolithRimDarkAnchor, 0.34f)
    val etchDarkBase = mixSrgb(base, MonolithRimDarkAnchor, 0.36f)
    return MonolithColors(
        base = base,
        baseLuma = luma,
        lightShadow = Color.White.copy(alpha = 0.84f),
        darkShadow = darkShadowBase.copy(alpha = 0.54f),
        rimLight = Color.White.copy(alpha = 0.64f),
        rimDark = rimDarkBase.copy(alpha = 0.22f),
        etchDark = etchDarkBase.copy(alpha = 0.38f),
        etchLight = Color.White.copy(alpha = 0.78f),
    )
}

/** 纯新拟态声明式单参数微调表。 */
val NeumorphismTuningSchema: StyleTuningSchema = StyleTuningSchema(
    listOf(
        StyleTuningParam.FloatRange(
            key = NeumorphismKeyBevelStrength,
            label = "斜面高光强度",
            description = "调节 135° 斜面高光与暗边强度",
            min = 0f,
            max = 1.0f,
            step = 0.05f,
            defaultValue = DefaultBevelStrength,
        ),
    ),
)

internal fun transformMonolithPalette(
    baseScheme: ColorScheme,
    extendColors: ExtendColors,
    isDark: Boolean,
    @Suppress("UNUSED_PARAMETER") tuning: Map<String, StyleTuningValue>,
): ResolvedPackPalette {
    val mono = deriveMonolithColors(baseScheme.surfaceContainerHigh, baseScheme.surfaceContainer, isDark)
    val transformedScheme = baseScheme.copy(
        background = mono.base,
        surface = mono.base,
    )
    return ResolvedPackPalette(
        colorScheme = transformedScheme,
        extendColors = extendColors,
        namedColors = mapOf(
            MonolithColorKeys.BASE to mono.base,
            MonolithColorKeys.LIGHT_SHADOW to mono.lightShadow,
            MonolithColorKeys.DARK_SHADOW to mono.darkShadow,
            MonolithColorKeys.RIM_LIGHT to mono.rimLight,
            MonolithColorKeys.RIM_DARK to mono.rimDark,
            MonolithColorKeys.ETCH_DARK to mono.etchDark,
            MonolithColorKeys.ETCH_LIGHT to mono.etchLight,
        ),
    )
}

private val MonolithCardOuterShadows = listOf(
    ShadowLayerSpec(radiusDp = 15f, offsetXDp = -7f, offsetYDp = -7f, color = ColorSpec.Named(MonolithColorKeys.LIGHT_SHADOW)),
    ShadowLayerSpec(radiusDp = 15f, offsetXDp = 7f, offsetYDp = 7f, color = ColorSpec.Named(MonolithColorKeys.DARK_SHADOW)),
)
private val MonolithSmallOuterShadows = listOf(
    ShadowLayerSpec(radiusDp = 9f, offsetXDp = -4f, offsetYDp = -4f, color = ColorSpec.Named(MonolithColorKeys.LIGHT_SHADOW)),
    ShadowLayerSpec(radiusDp = 9f, offsetXDp = 4f, offsetYDp = 4f, color = ColorSpec.Named(MonolithColorKeys.DARK_SHADOW)),
)
private val MonolithFloatOuterShadows = listOf(
    ShadowLayerSpec(radiusDp = 20f, offsetXDp = -9f, offsetYDp = -9f, color = ColorSpec.Named(MonolithColorKeys.LIGHT_SHADOW)),
    ShadowLayerSpec(radiusDp = 20f, offsetXDp = 9f, offsetYDp = 9f, color = ColorSpec.Named(MonolithColorKeys.DARK_SHADOW)),
)
private val MonolithInsetShadows = listOf(
    ShadowLayerSpec(radiusDp = 9f, offsetXDp = 4f, offsetYDp = 4f, color = ColorSpec.Named(MonolithColorKeys.DARK_SHADOW)),
    ShadowLayerSpec(radiusDp = 9f, offsetXDp = -4f, offsetYDp = -4f, color = ColorSpec.Named(MonolithColorKeys.LIGHT_SHADOW)),
)

internal fun compileNeumorphismSurfaces(
    @Suppress("UNUSED_PARAMETER") palette: ResolvedPackPalette,
    @Suppress("UNUSED_PARAMETER") isDark: Boolean,
    tuning: Map<String, StyleTuningValue>,
    @Suppress("UNUSED_PARAMETER") allowGlass: Boolean,
): CompiledSurfacePack {
    val bevelStrength = tuning.floatTuning(NeumorphismKeyBevelStrength, DefaultBevelStrength).coerceIn(0f, 1.0f)
    val hasBevel = bevelStrength > BevelAlphaThreshold
    val baseFill = FillSpec.Solid(ColorSpec.Named(MonolithColorKeys.BASE), alpha = 1f)

    val raisedBevel = if (hasBevel) {
        RimStrokeSpec.DirectionalBevel(
            widthDp = 1f,
            lightColor = ColorSpec.Named(MonolithColorKeys.RIM_LIGHT),
            darkColor = ColorSpec.Named(MonolithColorKeys.RIM_DARK),
            alpha = bevelStrength,
        )
    } else {
        null
    }
    val insetBevel = if (hasBevel) {
        RimStrokeSpec.DirectionalBevel(
            widthDp = 1f,
            lightColor = ColorSpec.Named(MonolithColorKeys.RIM_DARK),
            darkColor = ColorSpec.Named(MonolithColorKeys.RIM_LIGHT),
            alpha = bevelStrength,
        )
    } else {
        null
    }

    val cardSpec = SurfaceSpec(fill = baseFill, outerShadows = MonolithCardOuterShadows, rimStroke = raisedBevel)
    val smallRaisedSpec = SurfaceSpec(fill = baseFill, outerShadows = MonolithSmallOuterShadows, rimStroke = raisedBevel)
    val floatSpec = SurfaceSpec(fill = baseFill, outerShadows = MonolithFloatOuterShadows, rimStroke = raisedBevel)
    val insetSpec = SurfaceSpec(fill = baseFill, innerShadows = MonolithInsetShadows, rimStroke = insetBevel)

    val specPack = SurfaceSpecPack(
        mapOf(
            SurfaceSlot.AssistantBubble to cardSpec,
            SurfaceSlot.UserBubble to cardSpec,
            SurfaceSlot.Composer to insetSpec,
            SurfaceSlot.Thinking to insetSpec,
            SurfaceSlot.Summary to cardSpec,
            SurfaceSlot.CodeBlock to insetSpec,
            SurfaceSlot.Details to cardSpec,
            SurfaceSlot.ImageBlock to cardSpec,
            SurfaceSlot.SnackbarSuccess to smallRaisedSpec.copy(
                stroke = hairlineStroke(bevelStrength, color = ColorSpec.Extend(ExtendColorSlot.Green2)),
            ),
            SurfaceSlot.SnackbarError to smallRaisedSpec.copy(
                stroke = hairlineStroke(bevelStrength, color = ColorSpec.Extend(ExtendColorSlot.Red2)),
            ),
            SurfaceSlot.BottomBar to floatSpec,
            SurfaceSlot.FoldedBox to cardSpec,
            SurfaceSlot.FoldedBoxDialog to floatSpec,
            SurfaceSlot.Pill to smallRaisedSpec,
            SurfaceSlot.Card to cardSpec,
            SurfaceSlot.CardSelected to insetSpec,
            SurfaceSlot.ControlRaised to smallRaisedSpec,
            SurfaceSlot.ControlInset to insetSpec,
            SurfaceSlot.DialogSurface to floatSpec,
            SurfaceSlot.DialogInset to insetSpec,
            SurfaceSlot.Badge to insetSpec,
        ),
    )

    val monolithBaseSpec = ColorSpec.Named(MonolithColorKeys.BASE)
    return CompiledSurfacePack(
        glassAllowedSlots = specPack,
        opaqueFallbackSlots = specPack,
        semantics = CompiledSurfaceSemantics(
            supportsGlass = false,
            usesChromaticNavLens = false,
            pageCanvasColor = monolithBaseSpec,
            cardContainerColor = monolithBaseSpec,
            insetContainerColor = monolithBaseSpec,
            dialogContainerColor = monolithBaseSpec,
            dividerColor = ColorSpec.Named(MonolithColorKeys.ETCH_DARK),
            etchedDividerDark = ColorSpec.Named(MonolithColorKeys.ETCH_DARK),
            etchedDividerLight = ColorSpec.Named(MonolithColorKeys.ETCH_LIGHT),
            userBubbleNeutralOnSurface = true,
        ),
    )
}
