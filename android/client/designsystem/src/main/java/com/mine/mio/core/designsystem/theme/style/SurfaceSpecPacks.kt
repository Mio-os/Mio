package com.mine.mio.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import com.mine.mio.core.designsystem.theme.Dimens

// 表面槽位（跨端同构 21 槽：聊天 14 槽 + 全局主板 7 槽，零 solidStyle 旁路）
enum class SurfaceSlot {
    AssistantBubble, UserBubble, Composer, Thinking, Summary, CodeBlock, Details, ImageBlock,
    SnackbarSuccess, SnackbarError, BottomBar, FoldedBox, FoldedBoxDialog, Pill,
    Card, CardSelected, ControlRaised, ControlInset, DialogSurface, DialogInset, Badge,
}

// 槽位 → 材质说明书整包（配置态纯数据；由各 StylePack 的 surfaceCompiler 产出全 21 槽）
@Immutable
data class SurfaceSpecPack(val slots: Map<SurfaceSlot, SurfaceSpec>) {
    operator fun get(slot: SurfaceSlot): SurfaceSpec =
        requireNotNull(slots[slot]) { "材质槽位未登记: $slot" }
}

private const val DefaultHairlineWidth = 1f
private const val HairlineAlphaThreshold = 0.01f
private const val GrainAlphaThreshold = 0.005f

internal fun hairlineStroke(
    borderOpacity: Float,
    color: ColorSpec = ColorSpec.GlassBorder,
    widthDp: Float = DefaultHairlineWidth,
): StrokeSpec? = if (borderOpacity <= HairlineAlphaThreshold) {
    null
} else {
    StrokeSpec(widthDp, color, borderOpacity)
}

internal fun grainEffectList(alpha: Float): List<EffectSpec> =
    if (alpha <= GrainAlphaThreshold) emptyList() else listOf(EffectSpec.Grain(alpha, GrainTextures.softNoise))

internal fun snackbarSurfaceSpec(
    bg: ColorSpec,
    border: ColorSpec,
    opacity: Float = 1f,
    grainAlpha: Float = 0f,
    borderOpacity: Float = 0f,
    elevationDp: Float = SurfaceElevation.Raised.dp,
): SurfaceSpec = SurfaceSpec(
    fill = FillSpec.Solid(bg, alpha = opacity),
    effects = grainEffectList(grainAlpha),
    stroke = hairlineStroke(borderOpacity, color = border, widthDp = Dimens.snackbarGlassBorderWidth.value),
    elevationDp = elevationDp,
)
