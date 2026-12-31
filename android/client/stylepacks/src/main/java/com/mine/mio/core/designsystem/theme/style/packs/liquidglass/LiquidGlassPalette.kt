package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.style.ColorSpec
import com.mine.mio.core.designsystem.theme.style.CompiledSurfacePack
import com.mine.mio.core.designsystem.theme.style.CompiledSurfaceSemantics
import com.mine.mio.core.designsystem.theme.style.EffectSpec
import com.mine.mio.core.designsystem.theme.style.ExtendColorSlot
import com.mine.mio.core.designsystem.theme.style.FillSpec
import com.mine.mio.core.designsystem.theme.style.RimStrokeSpec
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.ShadowLayerSpec
import com.mine.mio.core.designsystem.theme.style.StyleSettingSections
import com.mine.mio.core.designsystem.theme.style.StyleTuningParam
import com.mine.mio.core.designsystem.theme.style.StyleTuningSchema
import com.mine.mio.core.designsystem.theme.style.SurfaceElevation
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSpec
import com.mine.mio.core.designsystem.theme.style.SurfaceSpecPack
import com.mine.mio.core.designsystem.theme.style.floatTuning
import com.mine.mio.core.designsystem.theme.style.mixSrgb
import com.mine.mio.core.designsystem.theme.style.perceptualLuma
import com.mine.mio.core.designsystem.theme.style.snackbarSurfaceSpec
import com.mine.mio.core.designsystem.theme.style.standardAvatarSurgeParam
import com.mine.mio.core.designsystem.theme.style.standardMessageAnimationParam
import com.mine.mio.core.designsystem.theme.style.standardMessageBubbleParam
import com.mine.mio.core.designsystem.theme.style.standardScrollBounceParam
import com.mine.mio.core.designsystem.theme.resolveInkSlots
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.StyleTuningValue
import kotlin.math.roundToInt

internal const val LiquidGlassKeyOpacity = "glass_opacity"
internal const val LiquidGlassKeyBlur = "glass_blur"
internal const val LiquidGlassKeyRimStrength = "rim_strength"

private const val DefaultGlassOpacity = 0.68f
private const val DefaultGlassBlur = 22f
private const val DefaultRimStrength = 1.0f
private const val MinBlurDp = 4f
private const val ComposerBlurRatio = 0.9f
private const val PillBlurRatio = 0.85f
private const val OpaqueGlassFallbackAlpha = 0.92f
private const val HairlineWidth = 0.5f
private const val RimAlphaThreshold = 0.01f
private const val CardSelectedBlendFraction = 0.14f

private val LightCanvasAnchor = Color(0xFFF2F2F7)
private val DarkSheetAnchor = Color(0xFF1C1C1E)
private val LightCodeBg = Color(0xFFF4F4F8)
private val DarkCodeBg = Color(0xFF121214)
private val DarkGlassBase = Color(0xFF26262A)
private val LightSeparator = Color(0x263C3C43)
private val DarkSeparator = Color(0x7A545458)

private val DarkSurfaceContainerLow = Color(0xFF141416)
private val DarkSurfaceContainerHigh = Color(0xFF242428)
private val DarkSurfaceContainerHighest = Color(0xFF2C2C30)
private val DarkSurfaceBright = Color(0xFF2C2C30)
private val DarkSurfaceVariant = Color(0xFF1C1C1E)
private val DarkOutlineVariant = Color(0xFF3A3A3F)

private val LightSurfaceContainerLow = Color(0xFFF6F6FA)
private val LightSurfaceContainer = Color(0xFFEFEFF4)
private val LightSurfaceContainerHigh = Color(0xFFE7E7ED)
private val LightSurfaceContainerHighest = Color(0xFFDFDFE6)
private val LightSurfaceDim = Color(0xFFE5E5EB)
private val LightSurfaceVariant = Color(0xFFEBEBF0)
private val LightOutlineVariant = Color(0xFFD1D1D6)

private fun neutralMutedTint(color: Color): Color {
    val g = perceptualLuma(color).coerceIn(0f, 1f)
    return mixSrgb(Color(red = g, green = g, blue = g, alpha = color.alpha), color, 0.18f)
}

internal object LiquidGlassColorKeys {
    const val CANVAS = "lg.canvas"
    const val SHEET = "lg.sheet"
    const val CODE_BG = "lg.codeBg"
    const val GLASS_BG = "lg.glassBg"
    const val GLASS_BORDER = "lg.glassBorder"
    const val RIM_TOP = "lg.rimTop"
    const val RIM_BOTTOM = "lg.rimBottom"
    const val SEPARATOR = "lg.separator"
    const val SHADOW_ISLAND_PRIMARY = "lg.shadowIslandPrimary"
    const val SHADOW_ISLAND_SECONDARY = "lg.shadowIslandSecondary"
    const val SHADOW_CARD = "lg.shadowCard"
}

@Immutable
data class LiquidGlassColors(
    val canvas: Color,
    val sheet: Color,
    val separator: Color,
    val codeBg: Color,
    val glassBg: Color,
    val glassBorder: Color,
    val rimTop: Color,
    val rimBottom: Color,
    val shadowIslandPrimary: Color,
    val shadowIslandSecondary: Color,
    val shadowCard: Color,
)

/**
 * 液态玻璃自持色学派生器：无色光学水晶控制层 + 高对比内容卡（暗色真 OLED `#000000` 画布，浅色纯白卡片）。
 */
fun deriveLiquidGlassColors(
    surfaceContainer: Color,
    isDark: Boolean,
): LiquidGlassColors {
    val mutedTint = neutralMutedTint(surfaceContainer)
    if (isDark) {
        return LiquidGlassColors(
            canvas = Color.Black,
            sheet = mixSrgb(DarkSheetAnchor, mutedTint, 0.16f),
            separator = DarkSeparator,
            codeBg = DarkCodeBg,
            glassBg = DarkGlassBase.copy(alpha = DefaultGlassOpacity),
            glassBorder = Color.White.copy(alpha = 0.11f),
            rimTop = Color.White.copy(alpha = 0.18f),
            rimBottom = Color.White.copy(alpha = 0.06f),
            shadowIslandPrimary = Color(0x85000000L),
            shadowIslandSecondary = Color(0x57000000L),
            shadowCard = Color(0x47000000L),
        )
    }
    return LiquidGlassColors(
        canvas = mixSrgb(LightCanvasAnchor, mutedTint, 0.22f),
        sheet = Color.White,
        separator = LightSeparator,
        codeBg = LightCodeBg,
        glassBg = Color.White.copy(alpha = DefaultGlassOpacity),
        glassBorder = Color.Black.copy(alpha = 0.065f),
        rimTop = Color.White.copy(alpha = 0.92f),
        rimBottom = Color.White.copy(alpha = 0.44f),
        shadowIslandPrimary = Color(0x14000000L),
        shadowIslandSecondary = Color(0x0D000000L),
        shadowCard = Color(0x0A000000L),
    )
}

/** 液态玻璃声明式光学微调与自治行为设置表。 */
val LiquidGlassTuningSchema: StyleTuningSchema = StyleTuningSchema(
    listOf(
        StyleTuningParam.FloatRange(
            key = LiquidGlassKeyOpacity,
            label = "水晶不透明度",
            description = "调节悬浮水晶层的透光浓度",
            min = 0.45f,
            max = 0.95f,
            step = 0.05f,
            defaultValue = DefaultGlassOpacity,
            section = StyleSettingSections.SURFACE,
        ),
        StyleTuningParam.FloatRange(
            key = LiquidGlassKeyBlur,
            label = "水晶模糊半径",
            description = "调节悬浮导航与胶囊的折射模糊深度",
            min = 8f,
            max = 32f,
            step = 2f,
            defaultValue = DefaultGlassBlur,
            unit = "dp",
            section = StyleSettingSections.SURFACE,
        ),
        StyleTuningParam.FloatRange(
            key = LiquidGlassKeyRimStrength,
            label = "高光边强度",
            description = "调节光学边缘与发丝分割线亮度",
            min = 0f,
            max = 1.0f,
            step = 0.05f,
            defaultValue = DefaultRimStrength,
            section = StyleSettingSections.SURFACE,
        ),
        standardMessageBubbleParam(),
        standardAvatarSurgeParam(),
        standardMessageAnimationParam(),
        standardScrollBounceParam(),
    ),
)

internal fun transformLiquidGlassPalette(
    baseInput: BaseColorInput,
    @Suppress("UNUSED_PARAMETER") tuning: Map<String, StyleTuningValue>,
): ResolvedStyleColors {
    val baseScheme = baseInput.scheme
    val isDark = baseInput.isDark
    val lg = deriveLiquidGlassColors(baseScheme.surfaceContainer, isDark)
    val transformedScheme = if (isDark) {
        baseScheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceDim = Color.Black,
            surfaceBright = DarkSurfaceBright,
            surfaceVariant = DarkSurfaceVariant,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = DarkSurfaceContainerLow,
            surfaceContainer = lg.sheet,
            surfaceContainerHigh = DarkSurfaceContainerHigh,
            surfaceContainerHighest = DarkSurfaceContainerHighest,
            outlineVariant = DarkOutlineVariant,
        )
    } else {
        baseScheme.copy(
            background = lg.canvas,
            surface = lg.canvas,
            surfaceBright = Color.White,
            surfaceDim = LightSurfaceDim,
            surfaceVariant = LightSurfaceVariant,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = LightSurfaceContainerLow,
            surfaceContainer = LightSurfaceContainer,
            surfaceContainerHigh = LightSurfaceContainerHigh,
            surfaceContainerHighest = LightSurfaceContainerHighest,
            outlineVariant = LightOutlineVariant,
        )
    }
    val resolvedText = textColors(transformedScheme, baseInput.extendColors)
    return ResolvedStyleColors(
        colorScheme = transformedScheme,
        textColors = resolvedText,
        extendColors = baseInput.extendColors,
        codeHighlightColors = baseInput.codeHighlightColors.copy(fallback = transformedScheme.onSurface),
        flow = baseInput.flow,
        ink = resolveInkSlots(baseInput.ink, isDark, resolvedText.primary, resolvedText.secondary),
        namedColors = mapOf(
            LiquidGlassColorKeys.CANVAS to lg.canvas,
            LiquidGlassColorKeys.SHEET to lg.sheet,
            LiquidGlassColorKeys.CODE_BG to lg.codeBg,
            LiquidGlassColorKeys.GLASS_BG to lg.glassBg,
            LiquidGlassColorKeys.GLASS_BORDER to lg.glassBorder,
            LiquidGlassColorKeys.RIM_TOP to lg.rimTop,
            LiquidGlassColorKeys.RIM_BOTTOM to lg.rimBottom,
            LiquidGlassColorKeys.SEPARATOR to lg.separator,
            LiquidGlassColorKeys.SHADOW_ISLAND_PRIMARY to lg.shadowIslandPrimary,
            LiquidGlassColorKeys.SHADOW_ISLAND_SECONDARY to lg.shadowIslandSecondary,
            LiquidGlassColorKeys.SHADOW_CARD to lg.shadowCard,
        ),
    )
}

private val IslandOuterShadows = listOf(
    ShadowLayerSpec(
        radiusDp = 18f,
        offsetYDp = 4f,
        color = ColorSpec.Named(LiquidGlassColorKeys.SHADOW_ISLAND_PRIMARY),
    ),
    ShadowLayerSpec(
        radiusDp = 2f,
        offsetYDp = 1f,
        color = ColorSpec.Named(LiquidGlassColorKeys.SHADOW_ISLAND_SECONDARY),
    ),
)

private val IslandInnerShadows = listOf(
    ShadowLayerSpec(
        radiusDp = 1f,
        offsetYDp = 0.75f,
        color = ColorSpec.Named(LiquidGlassColorKeys.RIM_TOP),
    ),
    ShadowLayerSpec(
        radiusDp = 0.75f,
        offsetYDp = -0.5f,
        color = ColorSpec.Named(LiquidGlassColorKeys.RIM_BOTTOM),
    ),
)

private val CardOuterShadows = listOf(
    ShadowLayerSpec(
        radiusDp = 2f,
        offsetYDp = 1f,
        color = ColorSpec.Named(LiquidGlassColorKeys.SHADOW_CARD),
    ),
)

internal fun compileLiquidGlassSurfaces(
    @Suppress("UNUSED_PARAMETER") colors: ResolvedStyleColors,
    @Suppress("UNUSED_PARAMETER") isDark: Boolean,
    tuning: Map<String, StyleTuningValue>,
    allowGlass: Boolean,
): CompiledSurfacePack {
    val opacity = tuning.floatTuning(LiquidGlassKeyOpacity, DefaultGlassOpacity).coerceIn(0.45f, 0.95f)
    val blurDp = tuning.floatTuning(LiquidGlassKeyBlur, DefaultGlassBlur).coerceIn(8f, 32f)
    val rimStrength = tuning.floatTuning(LiquidGlassKeyRimStrength, DefaultRimStrength).coerceIn(0f, 1.0f)

    val opaquePack = buildLiquidGlassSlotPack(
        opacity = opacity,
        blurDp = blurDp,
        rimStrength = rimStrength,
        emitGlass = false,
    )
    val glassPack = if (allowGlass) {
        buildLiquidGlassSlotPack(
            opacity = opacity,
            blurDp = blurDp,
            rimStrength = rimStrength,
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
            usesChromaticNavLens = true,
            staticBackdropBlurDp = blurDp,
            pageCanvasColor = ColorSpec.Named(LiquidGlassColorKeys.CANVAS),
            cardContainerColor = ColorSpec.Named(LiquidGlassColorKeys.SHEET),
            insetContainerColor = ColorSpec.Named(LiquidGlassColorKeys.CODE_BG),
            dialogContainerColor = ColorSpec.Named(LiquidGlassColorKeys.SHEET),
            dividerColor = ColorSpec.Named(LiquidGlassColorKeys.SEPARATOR),
            badgeContentColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
            etchedDividerDark = ColorSpec.Named(LiquidGlassColorKeys.SEPARATOR),
            etchedDividerLight = ColorSpec.Named(LiquidGlassColorKeys.RIM_TOP),
            selectedCardContentColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
            fieldContainerColor = ColorSpec.Named(LiquidGlassColorKeys.CODE_BG),
            fieldBorderColor = ColorSpec.Named(LiquidGlassColorKeys.SEPARATOR),
            fieldFocusedBorderColor = ColorSpec.Scheme(SchemeColorSlot.Primary),
            fieldReadOnlyBorderColor = ColorSpec.Named(LiquidGlassColorKeys.SEPARATOR),
            userBubbleNeutralOnSurface = false,
        ),
    )
}

private fun buildLiquidGlassSlotPack(
    opacity: Float,
    blurDp: Float,
    rimStrength: Float,
    emitGlass: Boolean,
): SurfaceSpecPack {
    val safeBlur = blurDp.coerceAtLeast(MinBlurDp)
    val rim = if (rimStrength <= RimAlphaThreshold) {
        null
    } else {
        RimStrokeSpec.Uniform(HairlineWidth, ColorSpec.Named(LiquidGlassColorKeys.GLASS_BORDER), rimStrength)
    }
    val contentSep = if (rimStrength <= RimAlphaThreshold) {
        null
    } else {
        RimStrokeSpec.Uniform(HairlineWidth, ColorSpec.Named(LiquidGlassColorKeys.SEPARATOR), rimStrength)
    }
    val glassFillColor = ColorSpec.Named(LiquidGlassColorKeys.GLASS_BG)
    val sheetColor = ColorSpec.Named(LiquidGlassColorKeys.SHEET)
    val codeColor = ColorSpec.Named(LiquidGlassColorKeys.CODE_BG)

    fun crystalIslandSlot(slotBlur: Float): SurfaceSpec = if (emitGlass) {
        SurfaceSpec(
            fill = FillSpec.None,
            effects = listOf(EffectSpec.Glass(blurDp = slotBlur, tint = glassFillColor, tintAlpha = opacity)),
            outerShadows = IslandOuterShadows,
            innerShadows = IslandInnerShadows,
            rimStroke = rim,
        )
    } else {
        SurfaceSpec(
            fill = FillSpec.Solid(glassFillColor, alpha = OpaqueGlassFallbackAlpha),
            outerShadows = IslandOuterShadows,
            innerShadows = IslandInnerShadows,
            rimStroke = rim,
        )
    }

    val cardSheetSlot = SurfaceSpec(
        fill = FillSpec.Solid(sheetColor, alpha = 1f),
        outerShadows = CardOuterShadows,
    )
    val dialogSheetSlot = SurfaceSpec(
        fill = FillSpec.Solid(sheetColor, alpha = 1f),
        outerShadows = IslandOuterShadows,
        innerShadows = IslandInnerShadows,
        rimStroke = rim,
    )
    val codeSlot = SurfaceSpec(
        fill = FillSpec.Solid(codeColor, alpha = 1f),
        rimStroke = contentSep,
    )

    return SurfaceSpecPack(
        mapOf(
            SurfaceSlot.AssistantBubble to cardSheetSlot,
            SurfaceSlot.UserBubble to SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.Primary), alpha = 1f),
            ),
            SurfaceSlot.Composer to crystalIslandSlot((safeBlur * ComposerBlurRatio).roundToInt().coerceAtLeast(4).toFloat()),
            SurfaceSlot.Thinking to codeSlot,
            SurfaceSlot.Summary to cardSheetSlot,
            SurfaceSlot.CodeBlock to codeSlot,
            SurfaceSlot.Details to cardSheetSlot,
            SurfaceSlot.ImageBlock to cardSheetSlot,
            SurfaceSlot.SnackbarSuccess to snackbarSurfaceSpec(
                bg = ColorSpec.Extend(ExtendColorSlot.Green1),
                border = ColorSpec.Extend(ExtendColorSlot.Green2),
                opacity = 1f,
                borderOpacity = rimStrength,
                elevationDp = 0f,
            ).copy(outerShadows = IslandOuterShadows, innerShadows = IslandInnerShadows),
            SurfaceSlot.SnackbarError to snackbarSurfaceSpec(
                bg = ColorSpec.Extend(ExtendColorSlot.Red1),
                border = ColorSpec.Extend(ExtendColorSlot.Red2),
                opacity = 1f,
                borderOpacity = rimStrength,
                elevationDp = 0f,
            ).copy(outerShadows = IslandOuterShadows, innerShadows = IslandInnerShadows),
            SurfaceSlot.BottomBar to crystalIslandSlot(safeBlur),
            SurfaceSlot.FoldedBox to cardSheetSlot,
            SurfaceSlot.FoldedBoxDialog to dialogSheetSlot,
            SurfaceSlot.Pill to crystalIslandSlot((safeBlur * PillBlurRatio).roundToInt().coerceAtLeast(4).toFloat()),
            SurfaceSlot.Card to cardSheetSlot,
            SurfaceSlot.CardSelected to SurfaceSpec(
                fill = FillSpec.Solid(
                    ColorSpec.Blend(sheetColor, ColorSpec.Scheme(SchemeColorSlot.Primary), CardSelectedBlendFraction),
                    alpha = 1f,
                ),
                outerShadows = CardOuterShadows,
                rimStroke = contentSep,
            ),
            SurfaceSlot.ControlRaised to cardSheetSlot.copy(rimStroke = contentSep),
            SurfaceSlot.ControlInset to codeSlot,
            SurfaceSlot.DialogSurface to dialogSheetSlot,
            SurfaceSlot.DialogInset to codeSlot,
            SurfaceSlot.Badge to codeSlot,
        ),
    )
}
