package com.mine.mio.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.GlassTintAlpha
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.core.model.SurfaceStyleMode
import kotlin.math.roundToInt

// 表面槽位（冻结契约 13 槽）
enum class SurfaceSlot {
    AssistantBubble, UserBubble, Composer, Thinking, Summary, CodeBlock, Details, ImageBlock,
    SnackbarSuccess, SnackbarError, BottomBar, FoldedBox, FoldedBoxDialog,
}

// 槽位 → 材质说明书整包（配置态纯数据；单轨编译器产出全 13 槽）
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
 * 单轨唯一材质编译器（内置 3 包与用户自定义材质包完全共用本函数，零双轨特判）：
 * - Solid / Grain 基底：由 `opacity`、`grainOpacity`、`borderOpacity` 统一生成全 13 槽；
 * - Glass 基底：`allowGlass = true` 时按 `blurPx`（输入框按 0.75 比例缩放）与 `opacity`（作为 tintAlpha）生成毛玻璃，
 *   非透光槽与无采样源降级时按同配方混色底 + 颗粒兜底，保证可读性与原版 1:1 对齐。
 */
fun buildSurfaceSpecPack(
    rawRecipe: SurfacePackRecipe,
    allowGlass: Boolean = true,
): SurfaceSpecPack {
    val r = rawRecipe.normalized()
    val useGlass = r.baseKind == SurfaceBaseKind.Glass && allowGlass
    val isSolid = r.baseKind == SurfaceBaseKind.Solid
    val blockBlur = r.blurPx.coerceAtLeast(4f)
    val composerBlur = (blockBlur * 0.75f).roundToInt().coerceAtLeast(4).toFloat()
    // 玻璃基底的 opacity 代表透光 tintAlpha（出厂 0.6 = GlassTintAlpha），落回实底兜底时保持满不透明防文字穿底
    val solidFillAlpha = if (r.baseKind == SurfaceBaseKind.Glass) 1f else r.opacity
    val blendFraction = if (r.baseKind == SurfaceBaseKind.Glass) r.opacity else GlassTintAlpha
    val fallbackGrainAlpha = when (r.baseKind) {
        SurfaceBaseKind.Solid -> 0f
        SurfaceBaseKind.Grain -> r.grainOpacity
        SurfaceBaseKind.Glass -> DefaultFallbackGrainAlpha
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
                useHighContainer = isSolid,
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
        ),
    )
}

// 内置三包直接经同一编译器产出（纯数据驱动，零重复硬编码）
fun minePlainSpecs(): SurfaceSpecPack = buildSurfaceSpecPack(SurfacePackRecipes.Clean, allowGlass = false)

fun mineTextureSpecs(): SurfaceSpecPack = buildSurfaceSpecPack(SurfacePackRecipes.Grain, allowGlass = false)

fun mineGlassSpecs(): SurfaceSpecPack = buildSurfaceSpecPack(SurfacePackRecipes.Glass, allowGlass = true)

// 三档模式便捷入口（兼容既有调用方与单测）
fun surfaceSpecPack(mode: SurfaceStyleMode): SurfaceSpecPack =
    buildSurfaceSpecPack(SurfacePackRecipes.forMode(mode), allowGlass = mode == SurfaceStyleMode.Glass)
