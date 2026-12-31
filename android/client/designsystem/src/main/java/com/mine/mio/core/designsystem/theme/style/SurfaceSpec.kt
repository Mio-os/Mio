package com.mine.mio.core.designsystem.theme.style

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import com.mine.mio.core.designsystem.theme.GlassTintAlpha

// 材质系统 Spec 层（配置态）：纯通用协议，严禁出现任何具体风格包色表单例或静默回退。
// 各内置/外部风格包通过 ColorSpec.Named 引用本包 resolveColors 产出的自持命名色表，缺键直接 Fail-Fast。

sealed interface ColorSpec {
    @Immutable
    data class Scheme(val slot: SchemeColorSlot) : ColorSpec

    @Immutable
    data class Extend(val slot: ExtendColorSlot) : ColorSpec

    data object GlassBorder : ColorSpec

    @Immutable
    data class Blend(val base: ColorSpec, val overlay: ColorSpec, val fraction: Float) : ColorSpec

    @Immutable
    data class WithAlpha(val color: ColorSpec, val alpha: Float) : ColorSpec

    @Immutable
    data class Named(val key: String) : ColorSpec

    @Immutable
    data class Absolute(val argb: Long) : ColorSpec
}

enum class SchemeColorSlot {
    Background, Surface, SurfaceBright, SurfaceVariant,
    SurfaceContainer, SurfaceContainerLowest, SurfaceContainerLow, SurfaceContainerHigh, SurfaceContainerHighest,
    Primary, PrimaryContainer, OnPrimaryContainer, SecondaryContainer, OnSecondaryContainer,
    TertiaryContainer, OnTertiaryContainer, Error, Outline, OutlineVariant,
}

enum class ExtendColorSlot { Green1, Green2, Red1, Red2 }

sealed interface FillSpec {
    data object None : FillSpec

    @Immutable
    data class Solid(val color: ColorSpec, val alpha: Float = 1f) : FillSpec

    @Immutable
    data class Gradient(val colors: List<ColorSpec>, val stops: List<Float>, val angleDeg: Float) : FillSpec

    @Immutable
    data class Image(
        val source: ImageSource,
        val fit: ContentScale = ContentScale.Crop,
        val overlayAlpha: Float = 0f,
    ) : FillSpec
}

sealed interface ImageSource {
    @Immutable
    data class Uri(val value: String) : ImageSource

    @Immutable
    data class Resource(@param:DrawableRes val resId: Int) : ImageSource
}

sealed interface EffectSpec {
    @Immutable
    data class Glass(
        val blurDp: Float,
        val tint: ColorSpec,
        val tintAlpha: Float = GlassTintAlpha,
    ) : EffectSpec

    @Immutable
    data class Grain(val alpha: Float, val texture: GrainTexture) : EffectSpec
}

@Immutable
data class StrokeSpec(
    val widthDp: Float,
    val color: ColorSpec,
    val alpha: Float = 1f,
)

@Immutable
data class ShadowLayerSpec(
    val radiusDp: Float,
    val spreadDp: Float = 0f,
    val offsetXDp: Float = 0f,
    val offsetYDp: Float = 0f,
    val color: ColorSpec,
    val alpha: Float = 1f,
)

sealed interface RimStrokeSpec {
    @Immutable
    data class Uniform(
        val widthDp: Float,
        val color: ColorSpec,
        val alpha: Float = 1f,
    ) : RimStrokeSpec

    @Immutable
    data class DirectionalBevel(
        val widthDp: Float,
        val lightColor: ColorSpec,
        val darkColor: ColorSpec,
        val angleDeg: Float = 135f,
        val alpha: Float = 1f,
    ) : RimStrokeSpec
}

@Immutable
data class SurfaceSpec(
    val fill: FillSpec = FillSpec.None,
    val effects: List<EffectSpec> = emptyList(),
    val stroke: StrokeSpec? = null,
    val elevationDp: Float = 0f,
    val outerShadows: List<ShadowLayerSpec> = emptyList(),
    val innerShadows: List<ShadowLayerSpec> = emptyList(),
    val rimStroke: RimStrokeSpec? = null,
    val customModifier: (@Composable Modifier.(Shape) -> Modifier)? = null,
)
