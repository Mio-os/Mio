package com.mine.mio.core.designsystem.theme.style

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.layout.ContentScale
import com.mine.mio.core.designsystem.theme.GlassTintAlpha

// 材质系统 Spec 层（配置态）：纯数据、可序列化；Painter/Brush/HazeBlurStyle 一律不进本层，
// 只进 SurfaceEngine 解析出的 SurfaceStyle（渲染态）。渲染唯一收口仍是 Modifier.surface。

// 色源：主题槽位 / 语义扩展色 / 玻璃发丝描边（派生）/ 两色调和 / 绝对值
sealed interface ColorSpec {
    @Immutable
    data class Scheme(val slot: SchemeColorSlot) : ColorSpec

    @Immutable
    data class Extend(val slot: ExtendColorSlot) : ColorSpec

    data object GlassBorder : ColorSpec

    data object MonolithBase : ColorSpec
    data object MonolithLightShadow : ColorSpec
    data object MonolithDarkShadow : ColorSpec
    data object MonolithRimLight : ColorSpec
    data object MonolithRimDark : ColorSpec

    data object LiquidGlassCanvas : ColorSpec
    data object LiquidGlassSheet : ColorSpec
    data object LiquidGlassCodeBg : ColorSpec
    data object LiquidGlassFill : ColorSpec
    data object LiquidGlassBorder : ColorSpec
    data object LiquidGlassRimTop : ColorSpec
    data object LiquidGlassRimBottom : ColorSpec
    data object LiquidGlassSeparator : ColorSpec
    data object LiquidGlassShadowIslandPrimary : ColorSpec
    data object LiquidGlassShadowIslandSecondary : ColorSpec
    data object LiquidGlassShadowCard : ColorSpec

    // 底色与叠色按 fraction 调和：MineSolid 混色配方（tint × 背景）的表达
    @Immutable
    data class Blend(val base: ColorSpec, val overlay: ColorSpec, val fraction: Float) : ColorSpec

    @Immutable
    data class Absolute(val argb: Long) : ColorSpec
}

enum class SchemeColorSlot {
    Background, Surface, SurfaceBright, SurfaceVariant,
    SurfaceContainer, SurfaceContainerLowest, SurfaceContainerLow, SurfaceContainerHigh, SurfaceContainerHighest,
    Primary, PrimaryContainer, SecondaryContainer, TertiaryContainer, OnTertiaryContainer, Error, OutlineVariant,
}

enum class ExtendColorSlot { Green1, Green2, Red1, Red2 }

// 填充（互斥单选）：无色 / 纯色 / 渐变；Image 材质随 P4 落地再入册
sealed interface FillSpec {
    data object None : FillSpec

    // alpha 容器级透明度（如分页浮条 0.92、骨架块 0.65），收在填充内、调用点不再 .copy
    @Immutable
    data class Solid(val color: ColorSpec, val alpha: Float = 1f) : FillSpec

    // 渐变：色站序列 + 角度（CSS 语义：0° = 左→右、90° = 上→下）
    @Immutable
    data class Gradient(val colors: List<ColorSpec>, val stops: List<Float>, val angleDeg: Float) : FillSpec

    // 图片贴图（P4）：来源（相册 URI / 打包资源，不存 Painter）+ 铺法 + 可读性遮罩强度
    @Immutable
    data class Image(
        val source: ImageSource,
        val fit: ContentScale = ContentScale.Crop,
        val overlayAlpha: Float = 0f,
    ) : FillSpec
}

// 图片来源（可序列化，绝不存 Painter / Bitmap）
sealed interface ImageSource {
    @Immutable
    data class Uri(val value: String) : ImageSource

    @Immutable
    data class Resource(@DrawableRes val resId: Int) : ImageSource
}

// 效果（可组合叠加）：毛玻璃 / 磨砂颗粒；Lens 随 P6 落地再入册
sealed interface EffectSpec {
    // 毛玻璃：模糊半径 + tint 色源 + 叠色透明度（渲染时按 tintAlpha 叠色）
    @Immutable
    data class Glass(
        val blurDp: Float,
        val tint: ColorSpec,
        val tintAlpha: Float = GlassTintAlpha,
    ) : EffectSpec

    // 磨砂颗粒：softlight 噪点强度 + 贴图（resId 纯数据，可序列化）
    @Immutable
    data class Grain(val alpha: Float, val texture: GrainTexture) : EffectSpec
}

// 发丝描边：宽 + 色源 + 透明度系数（1f 为标准发丝描边，支持材质包自定义描边强弱）
@Immutable
data class StrokeSpec(
    val widthDp: Float,
    val color: ColorSpec,
    val alpha: Float = 1f,
)

// 通道 1 / 通道 3：外阴影与内阴影单层规格（支持纯新拟态双影与液态玻璃顶/底微内高光）
@Immutable
data class ShadowLayerSpec(
    val radiusDp: Float,
    val spreadDp: Float = 0f,
    val offsetXDp: Float = 0f,
    val offsetYDp: Float = 0f,
    val color: ColorSpec,
    val alpha: Float = 1f,
)

// 通道 4：方向性微描边规格（Uniform 单色发丝线 vs DirectionalBevel 135° 斜面高光边）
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

// 单表面完整外观说明书（配置态）→ SurfaceEngine.resolve → SurfaceStyle（渲染态）
@Immutable
data class SurfaceSpec(
    val fill: FillSpec = FillSpec.None,
    val effects: List<EffectSpec> = emptyList(),
    val stroke: StrokeSpec? = null,
    val elevationDp: Float = 0f,
    val outerShadows: List<ShadowLayerSpec> = emptyList(),
    val innerShadows: List<ShadowLayerSpec> = emptyList(),
    val rimStroke: RimStrokeSpec? = null,
)
