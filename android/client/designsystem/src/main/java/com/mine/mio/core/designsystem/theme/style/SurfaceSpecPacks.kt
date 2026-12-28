package com.mine.mio.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.GlassTintAlpha
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import kotlin.math.roundToInt

// 表面槽位（跨端同构 21 槽：聊天 14 槽 + 全局主板 7 槽，零 solidStyle 旁路）
enum class SurfaceSlot {
    AssistantBubble, UserBubble, Composer, Thinking, Summary, CodeBlock, Details, ImageBlock,
    SnackbarSuccess, SnackbarError, BottomBar, FoldedBox, FoldedBoxDialog, Pill,
    Card, CardSelected, ControlRaised, ControlInset, DialogSurface, DialogInset, Badge,
}

// 槽位 → 材质说明书整包（配置态纯数据；单轨编译器产出全 21 槽）
@Immutable
data class SurfaceSpecPack(val slots: Map<SurfaceSlot, SurfaceSpec>) {
    operator fun get(slot: SurfaceSlot): SurfaceSpec = requireNotNull(slots[slot]) { "材质槽位未登记: $slot" }
}

private const val HairlineWidth = 1f
private const val DefaultFallbackGrainAlpha = 0.2f

private fun hairline(borderOpacity: Float, color: ColorSpec = ColorSpec.GlassBorder, widthDp: Float = HairlineWidth): StrokeSpec? =
    if (borderOpacity <= 0.01f) null else StrokeSpec(widthDp, color, borderOpacity)

private fun grainEffects(alpha: Float): List<EffectSpec> =
    if (alpha <= 0.005f) emptyList() else listOf(EffectSpec.Grain(alpha, GrainTextures.softNoise))

// 单槽非玻璃配方：纯色或颗粒（opacity 控制填充不透明度，blendFraction 保持与出厂混色配方同档）
private fun solidOrGrainSpec(
    tint: ColorSpec,
    opacity: Float,
    blendFraction: Float,
    grainAlpha: Float,
    borderOpacity: Float,
) = SurfaceSpec(
    fill = FillSpec.Solid(
        color = ColorSpec.Blend(ColorSpec.Scheme(SchemeColorSlot.Background), tint, blendFraction),
        alpha = opacity,
    ),
    effects = grainEffects(grainAlpha),
    stroke = hairline(borderOpacity),
)

// 单槽玻璃配方：实时模糊 + tintAlpha 叠色 + 发丝描边
private fun glassSpec(
    tint: ColorSpec,
    blurDp: Float,
    tintAlpha: Float,
    borderOpacity: Float,
) = SurfaceSpec(
    fill = FillSpec.None,
    effects = listOf(EffectSpec.Glass(blurDp = blurDp, tint = tint, tintAlpha = tintAlpha)),
    stroke = hairline(borderOpacity),
)

private fun snackbarSpec(
    bg: ColorSpec,
    border: ColorSpec,
    opacity: Float,
    grainAlpha: Float,
    borderOpacity: Float,
) = SurfaceSpec(
    fill = FillSpec.Solid(bg, alpha = opacity),
    effects = grainEffects(grainAlpha),
    stroke = hairline(borderOpacity, color = border, widthDp = Dimens.snackbarGlassBorderWidth.value),
)

private fun bottomBarSpec(
    useHighContainer: Boolean,
    opacity: Float,
    grainAlpha: Float,
    borderOpacity: Float,
) = SurfaceSpec(
    fill = FillSpec.Solid(
        color = ColorSpec.Scheme(
            if (useHighContainer) SchemeColorSlot.SurfaceContainerHigh else SchemeColorSlot.SurfaceContainer,
        ),
        alpha = opacity,
    ),
    effects = grainEffects(grainAlpha),
    stroke = hairline(borderOpacity),
)

private fun dialogSpec(
    opacity: Float,
    blendFraction: Float,
    grainAlpha: Float,
    borderOpacity: Float,
) = SurfaceSpec(
    fill = FillSpec.Solid(
        color = ColorSpec.Blend(
            ColorSpec.Scheme(SchemeColorSlot.Background),
            ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
            blendFraction,
        ),
        alpha = opacity,
    ),
    effects = grainEffects(grainAlpha),
    stroke = hairline(borderOpacity),
)

/**
 * 单轨唯一材质编译器（内置 6 包与用户自定义材质包完全共用本函数，零双轨特判）：
 * - Monolith / LiquidGlass / Tonal 基底：分别走 4 通道哑光一体压模、无色光学水晶与零混色 M3E 色调层级编译，产出全 21 槽；
 * - Solid / Grain 基底：由 `opacity`、`grainOpacity`、`borderOpacity` 统一生成全 21 槽；
 * - Glass 基底：`allowGlass = true` 时按 `blurPx`（输入框按 0.75 比例缩放）与 `opacity`（作为 tintAlpha）生成毛玻璃，
 *   非透光槽与无采样源降级时按同配方混色底 + 颗粒兜底，保证可读性与原版 1:1 对齐。
 */
fun buildSurfaceSpecPack(
    rawRecipe: SurfacePackRecipe,
    allowGlass: Boolean = true,
): SurfaceSpecPack {
    val r = rawRecipe.normalized()
    val builder = SPEC_PACK_BUILDERS[r.baseKind] ?: ::buildStandardSurfaceSpecPack
    return builder(r, allowGlass)
}

private val SPEC_PACK_BUILDERS: Map<SurfaceBaseKind, (SurfacePackRecipe, Boolean) -> SurfaceSpecPack> = mapOf(
    SurfaceBaseKind.Solid to ::buildStandardSurfaceSpecPack,
    SurfaceBaseKind.Grain to ::buildStandardSurfaceSpecPack,
    SurfaceBaseKind.Glass to ::buildStandardSurfaceSpecPack,
    SurfaceBaseKind.Monolith to { r, _ -> buildMonolithSpecPack(r.borderOpacity) },
    SurfaceBaseKind.LiquidGlass to ::buildLiquidGlassSpecPack,
    SurfaceBaseKind.Tonal to { _, _ -> buildTonalSpecPack() },
)

private fun buildStandardSurfaceSpecPack(
    r: SurfacePackRecipe,
    allowGlass: Boolean,
): SurfaceSpecPack {
    val useGlass = r.baseKind.supportsBlur && allowGlass
    val useHighBottomBar = !r.baseKind.supportsBlur && !r.baseKind.supportsGrain
    val blockBlur = r.blurPx.coerceAtLeast(4f)
    val composerBlur = (blockBlur * 0.75f).roundToInt().coerceAtLeast(4).toFloat()
    // 玻璃基底的 opacity 代表透光 tintAlpha（出厂 0.6 = GlassTintAlpha），落回实底兜底时保持满不透明防文字穿底
    val solidFillAlpha = if (r.baseKind.supportsBlur) 1f else r.opacity
    val blendFraction = if (r.baseKind.supportsBlur) r.opacity else GlassTintAlpha
    val fallbackGrainAlpha = when {
        r.baseKind.supportsGrain -> r.grainOpacity
        r.baseKind.supportsBlur -> DefaultFallbackGrainAlpha
        else -> 0f
    }

    fun contentSlot(tint: ColorSpec, blurDp: Float = blockBlur): SurfaceSpec =
        if (useGlass) {
            glassSpec(tint, blurDp, tintAlpha = r.opacity, borderOpacity = r.borderOpacity)
        } else {
            solidOrGrainSpec(tint, solidFillAlpha, blendFraction, fallbackGrainAlpha, r.borderOpacity)
        }

    return SurfaceSpecPack(
        mapOf(
            SurfaceSlot.AssistantBubble to contentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
            SurfaceSlot.UserBubble to contentSlot(ColorSpec.Scheme(SchemeColorSlot.PrimaryContainer)),
            SurfaceSlot.Composer to contentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow), composerBlur),
            SurfaceSlot.Thinking to contentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
            SurfaceSlot.Summary to contentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow)),
            SurfaceSlot.CodeBlock to contentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
            SurfaceSlot.Details to contentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
            SurfaceSlot.ImageBlock to contentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
            SurfaceSlot.SnackbarSuccess to snackbarSpec(
                bg = ColorSpec.Extend(ExtendColorSlot.Green1),
                border = ColorSpec.Extend(ExtendColorSlot.Green2),
                opacity = solidFillAlpha,
                grainAlpha = fallbackGrainAlpha,
                borderOpacity = r.borderOpacity,
            ),
            SurfaceSlot.SnackbarError to snackbarSpec(
                bg = ColorSpec.Extend(ExtendColorSlot.Red1),
                border = ColorSpec.Extend(ExtendColorSlot.Red2),
                opacity = solidFillAlpha,
                grainAlpha = fallbackGrainAlpha,
                borderOpacity = r.borderOpacity,
            ),
            SurfaceSlot.BottomBar to bottomBarSpec(
                useHighContainer = useHighBottomBar,
                opacity = solidFillAlpha,
                grainAlpha = fallbackGrainAlpha,
                borderOpacity = r.borderOpacity,
            ),
            SurfaceSlot.FoldedBox to contentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
            SurfaceSlot.FoldedBoxDialog to dialogSpec(
                opacity = solidFillAlpha,
                blendFraction = blendFraction,
                grainAlpha = fallbackGrainAlpha,
                borderOpacity = r.borderOpacity,
            ),
            SurfaceSlot.Pill to contentSlot(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), composerBlur),
            SurfaceSlot.Card to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceBright))),
            SurfaceSlot.CardSelected to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.PrimaryContainer))),
            SurfaceSlot.ControlRaised to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceBright))),
            SurfaceSlot.ControlInset to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh))),
            SurfaceSlot.DialogSurface to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh))),
            SurfaceSlot.DialogInset to SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
                stroke = StrokeSpec(1f, ColorSpec.Scheme(SchemeColorSlot.OutlineVariant), 0.45f),
            ),
            SurfaceSlot.Badge to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.Primary), alpha = 0.12f)),
        ),
    )
}

private fun buildMonolithSpecPack(borderOpacity: Float): SurfaceSpecPack {
    val base = SurfaceSpec(
        fill = FillSpec.Solid(ColorSpec.MonolithBase, alpha = 1f),
    )
    return SurfaceSpecPack(
        mapOf(
            SurfaceSlot.AssistantBubble to base,
            SurfaceSlot.UserBubble to base,
            SurfaceSlot.Composer to base,
            SurfaceSlot.Thinking to base,
            SurfaceSlot.Summary to base,
            SurfaceSlot.CodeBlock to base,
            SurfaceSlot.Details to base,
            SurfaceSlot.ImageBlock to base,
            SurfaceSlot.SnackbarSuccess to SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.MonolithBase, alpha = 1f),
                stroke = hairline(borderOpacity, color = ColorSpec.Extend(ExtendColorSlot.Green2)),
            ),
            SurfaceSlot.SnackbarError to SurfaceSpec(
                fill = FillSpec.Solid(ColorSpec.MonolithBase, alpha = 1f),
                stroke = hairline(borderOpacity, color = ColorSpec.Extend(ExtendColorSlot.Red2)),
            ),
            SurfaceSlot.BottomBar to base,
            SurfaceSlot.FoldedBox to base,
            SurfaceSlot.FoldedBoxDialog to base,
            SurfaceSlot.Pill to base,
            SurfaceSlot.Card to base,
            SurfaceSlot.CardSelected to base,
            SurfaceSlot.ControlRaised to base,
            SurfaceSlot.ControlInset to base,
            SurfaceSlot.DialogSurface to base,
            SurfaceSlot.DialogInset to base,
            SurfaceSlot.Badge to base,
        ),
    )
}

private fun buildLiquidGlassSpecPack(
    r: SurfacePackRecipe,
    allowGlass: Boolean,
): SurfaceSpecPack {
    val blurDp = r.blurPx.coerceAtLeast(4f)
    val rim = if (r.borderOpacity <= 0.01f) null else RimStrokeSpec.Uniform(0.5f, ColorSpec.LiquidGlassBorder, r.borderOpacity)
    val contentSep = if (r.borderOpacity <= 0.01f) null else RimStrokeSpec.Uniform(0.5f, ColorSpec.LiquidGlassSeparator, r.borderOpacity)

    fun crystalSlot(slotBlur: Float): SurfaceSpec = if (allowGlass) {
        SurfaceSpec(
            fill = FillSpec.None,
            effects = listOf(EffectSpec.Glass(blurDp = slotBlur, tint = ColorSpec.LiquidGlassFill, tintAlpha = r.opacity)),
            rimStroke = rim,
        )
    } else {
        SurfaceSpec(
            fill = FillSpec.Solid(ColorSpec.LiquidGlassFill, alpha = 0.92f),
            rimStroke = rim,
        )
    }

    val sheetSlot = SurfaceSpec(fill = FillSpec.Solid(ColorSpec.LiquidGlassSheet, alpha = 1f))
    val codeSlot = SurfaceSpec(fill = FillSpec.Solid(ColorSpec.LiquidGlassCodeBg, alpha = 1f), rimStroke = contentSep)

    return SurfaceSpecPack(
        mapOf(
            SurfaceSlot.AssistantBubble to sheetSlot,
            SurfaceSlot.UserBubble to SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.Primary), alpha = 1f)),
            SurfaceSlot.Composer to crystalSlot((blurDp * 0.9f).roundToInt().coerceAtLeast(4).toFloat()),
            SurfaceSlot.Thinking to codeSlot,
            SurfaceSlot.Summary to sheetSlot,
            SurfaceSlot.CodeBlock to codeSlot,
            SurfaceSlot.Details to sheetSlot,
            SurfaceSlot.ImageBlock to sheetSlot,
            SurfaceSlot.SnackbarSuccess to snackbarSpec(
                bg = ColorSpec.Extend(ExtendColorSlot.Green1),
                border = ColorSpec.Extend(ExtendColorSlot.Green2),
                opacity = 1f,
                grainAlpha = 0f,
                borderOpacity = r.borderOpacity,
            ),
            SurfaceSlot.SnackbarError to snackbarSpec(
                bg = ColorSpec.Extend(ExtendColorSlot.Red1),
                border = ColorSpec.Extend(ExtendColorSlot.Red2),
                opacity = 1f,
                grainAlpha = 0f,
                borderOpacity = r.borderOpacity,
            ),
            SurfaceSlot.BottomBar to crystalSlot(blurDp),
            SurfaceSlot.FoldedBox to sheetSlot,
            SurfaceSlot.FoldedBoxDialog to sheetSlot.copy(rimStroke = rim),
            SurfaceSlot.Pill to crystalSlot((blurDp * 0.85f).roundToInt().coerceAtLeast(4).toFloat()),
            SurfaceSlot.Card to sheetSlot,
            SurfaceSlot.CardSelected to SurfaceSpec(
                fill = FillSpec.Solid(
                    ColorSpec.Blend(ColorSpec.LiquidGlassSheet, ColorSpec.Scheme(SchemeColorSlot.Primary), 0.14f),
                    alpha = 1f,
                ),
                rimStroke = contentSep,
            ),
            SurfaceSlot.ControlRaised to sheetSlot.copy(rimStroke = contentSep),
            SurfaceSlot.ControlInset to codeSlot,
            SurfaceSlot.DialogSurface to sheetSlot.copy(rimStroke = rim),
            SurfaceSlot.DialogInset to codeSlot,
            SurfaceSlot.Badge to codeSlot,
        ),
    )
}

private fun buildTonalSpecPack(): SurfaceSpecPack {
    fun tonal(slot: SchemeColorSlot) = SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(slot), alpha = 1f))
    val lowest = tonal(SchemeColorSlot.SurfaceContainerLowest)
    val low = tonal(SchemeColorSlot.SurfaceContainerLow)
    val container = tonal(SchemeColorSlot.SurfaceContainer)
    val high = tonal(SchemeColorSlot.SurfaceContainerHigh)
    val highest = tonal(SchemeColorSlot.SurfaceContainerHighest)
    return SurfaceSpecPack(
        mapOf(
            SurfaceSlot.AssistantBubble to high,
            SurfaceSlot.UserBubble to tonal(SchemeColorSlot.PrimaryContainer),
            SurfaceSlot.Composer to highest,
            SurfaceSlot.Thinking to container,
            SurfaceSlot.Summary to low,
            SurfaceSlot.CodeBlock to container,
            SurfaceSlot.Details to low,
            SurfaceSlot.ImageBlock to low,
            SurfaceSlot.SnackbarSuccess to snackbarSpec(
                bg = ColorSpec.Extend(ExtendColorSlot.Green1),
                border = ColorSpec.Extend(ExtendColorSlot.Green2),
                opacity = 1f,
                grainAlpha = 0f,
                borderOpacity = 0f,
            ),
            SurfaceSlot.SnackbarError to snackbarSpec(
                bg = ColorSpec.Extend(ExtendColorSlot.Red1),
                border = ColorSpec.Extend(ExtendColorSlot.Red2),
                opacity = 1f,
                grainAlpha = 0f,
                borderOpacity = 0f,
            ),
            SurfaceSlot.BottomBar to high,
            SurfaceSlot.FoldedBox to high,
            SurfaceSlot.FoldedBoxDialog to high,
            SurfaceSlot.Pill to high,
            SurfaceSlot.Card to lowest,
            SurfaceSlot.CardSelected to tonal(SchemeColorSlot.SecondaryContainer),
            SurfaceSlot.ControlRaised to lowest,
            SurfaceSlot.ControlInset to container,
            SurfaceSlot.DialogSurface to high,
            SurfaceSlot.DialogInset to container,
            SurfaceSlot.Badge to tonal(SchemeColorSlot.TertiaryContainer),
        ),
    )
}

// 内置六包直接经同一编译器产出（纯数据驱动，零重复硬编码）
fun minePlainSpecs(): SurfaceSpecPack = buildSurfaceSpecPack(SurfacePackRecipes.Clean, allowGlass = false)

fun mineTextureSpecs(): SurfaceSpecPack = buildSurfaceSpecPack(SurfacePackRecipes.Grain, allowGlass = false)

fun mineGlassSpecs(): SurfaceSpecPack = buildSurfaceSpecPack(SurfacePackRecipes.Glass, allowGlass = true)

fun mineNeumorphismSpecs(): SurfaceSpecPack = buildSurfaceSpecPack(SurfacePackRecipes.Neumorphism, allowGlass = false)

fun mineLiquidGlassSpecs(): SurfaceSpecPack = buildSurfaceSpecPack(SurfacePackRecipes.LiquidGlass, allowGlass = true)

fun mineTonalSpecs(): SurfaceSpecPack = buildSurfaceSpecPack(SurfacePackRecipes.Tonal, allowGlass = false)
