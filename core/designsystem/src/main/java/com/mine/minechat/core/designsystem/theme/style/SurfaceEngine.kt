package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.extendColors
import com.mine.minechat.core.designsystem.theme.glassBorderColor
import com.mine.minechat.core.designsystem.theme.glassHazeStyle
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import dev.chrisbanes.haze.HazeState

// 表面引擎：玻璃判据唯一居住地（glassEnabled × 采样源在位）+ 槽位寻址 + 单槽解析。
// 调用方只报「哪个槽 + 有无采样源」，不再自拼 glassBlur && hazeState != null 判据。

// 色源解析：Spec 的主题引用 → 组合期实色
@Composable
internal fun resolveColorSpec(spec: ColorSpec): Color = when (spec) {
    is ColorSpec.Scheme -> schemeColor(spec.slot)
    is ColorSpec.Extend -> extendColor(spec.slot)
    ColorSpec.GlassBorder -> glassBorderColor()
    is ColorSpec.Blend -> lerp(resolveColorSpec(spec.base), resolveColorSpec(spec.overlay), spec.fraction)
    is ColorSpec.Absolute -> Color(spec.argb)
}

@Composable
private fun schemeColor(slot: SchemeColorSlot): Color {
    val scheme = MaterialTheme.colorScheme
    return when (slot) {
        SchemeColorSlot.Background -> scheme.background
        SchemeColorSlot.Surface -> scheme.surface
        SchemeColorSlot.SurfaceBright -> scheme.surfaceBright
        SchemeColorSlot.SurfaceVariant -> scheme.surfaceVariant
        SchemeColorSlot.SurfaceContainer -> scheme.surfaceContainer
        SchemeColorSlot.SurfaceContainerLow -> scheme.surfaceContainerLow
        SchemeColorSlot.SurfaceContainerHigh -> scheme.surfaceContainerHigh
        SchemeColorSlot.SurfaceContainerHighest -> scheme.surfaceContainerHighest
        SchemeColorSlot.PrimaryContainer -> scheme.primaryContainer
        SchemeColorSlot.SecondaryContainer -> scheme.secondaryContainer
        SchemeColorSlot.TertiaryContainer -> scheme.tertiaryContainer
        SchemeColorSlot.Error -> scheme.error
    }
}

@Composable
private fun extendColor(slot: ExtendColorSlot): Color {
    val extend = MaterialTheme.extendColors
    return when (slot) {
        ExtendColorSlot.Green1 -> extend.green1
        ExtendColorSlot.Green2 -> extend.green2
        ExtendColorSlot.Red1 -> extend.red1
        ExtendColorSlot.Red2 -> extend.red2
    }
}

// 单表面解析：配置态 Spec → 渲染态 SurfaceStyle（与旧两包逐像素对齐）。
// Glass 替换填充（采身后，底填充无意义）；Grain 以 Solid 底为宿主叠噪点。
@Composable
fun resolveSurfaceStyle(spec: SurfaceSpec): SurfaceStyle {
    var fill: SurfaceFill = SurfaceFill.Solid(Color.Transparent)
    when (val f = spec.fill) {
        FillSpec.None -> {}
        is FillSpec.Solid -> fill = SurfaceFill.Solid(resolveColorSpec(f.color).copy(alpha = f.alpha))
        is FillSpec.Gradient -> fill = SurfaceFill.Gradient(
            colors = f.colors.map { resolveColorSpec(it) },
            stops = f.stops.takeIf { it.isNotEmpty() },
            angleDeg = f.angleDeg,
        )
        is FillSpec.Image -> fill = resolveImageFill(f)
    }
    for (effect in spec.effects) {
        when (effect) {
            is EffectSpec.Glass -> {
                val tint = resolveColorSpec(effect.tint)
                fill = SurfaceFill.Glass(tint, effect.blurDp.dp, glassHazeStyle(tint, effect.blurDp.dp))
            }
            is EffectSpec.Grain -> {
                // 颗粒只叠纯色底；渐变/图片底不叠（组合规则裁剪，§3.2）——不报错不吞填充
                val base = (fill as? SurfaceFill.Solid)?.color
                if (base != null) {
                    fill = SurfaceFill.Grain(base, rememberGrainBrush(effect.texture), effect.alpha)
                }
            }
        }
    }
    val stroke = spec.stroke?.let { SurfaceStroke(it.widthDp.dp, resolveColorSpec(it.color)) }
    return SurfaceStyle(fill, stroke, spec.elevationDp.dp)
}

// 图片填充解析：Coil 异步加载 + 就绪态进渲染态。Coil3 的 painter.state 是 StateFlow
// （非 Compose 快照 State）——必须 collectAsState 订阅，加载完成自动重组换 ready（黑屏事故定罪）
@Composable
private fun resolveImageFill(spec: FillSpec.Image): SurfaceFill.Image {
    val painter = when (val source = spec.source) {
        is ImageSource.Uri -> rememberAsyncImagePainter(source.value)
        is ImageSource.Resource -> rememberAsyncImagePainter(source.resId)
    }
    val state by painter.state.collectAsState()
    return SurfaceFill.Image(
        painter = painter,
        fit = spec.fit,
        overlayColor = resolveColorSpec(ColorSpec.Scheme(SchemeColorSlot.Background)),
        overlayAlpha = spec.overlayAlpha,
        ready = state is AsyncImagePainter.State.Success,
    )
}

// 引擎本体：玻璃偏好由页面根注入（rememberSurfaceEngine），采样源逐调用点上报；
// 材质配置三级解析（D4/D17）：槽位覆盖 > 全局默认 > 内置包（覆盖/全局存在时玻璃闸只对回退包起作用）
@Stable
class SurfaceEngine(
    val glassEnabled: Boolean,
    internal val config: MaterialConfig = MaterialConfig(),
) {

    // 三级解析（纯函数，单测口径）
    internal fun specFor(slot: SurfaceSlot, useGlass: Boolean): SurfaceSpec =
        config.slotOverrides[slot.name]
            ?: config.global
            ?: surfaceSpecPack(useGlass)[slot]

    // 槽位解析：玻璃开关 × 采样源在位 → 玻璃规格，否则颗粒规格；只解析本槽，不再整包重建
    @Composable
    fun surface(slot: SurfaceSlot, hazeState: HazeState?): SurfaceStyle =
        resolveSurfaceStyle(specFor(slot, glassEnabled && hazeState != null))

    // 槽位解析（环境采样源，D15）：取最近祖先 Backdrop，各作用域各采各的；
    // 深度超 D16 预算的作用域玻璃自动降颗粒
    @Composable
    fun surface(slot: SurfaceSlot): SurfaceStyle =
        surface(slot, backdropHazeFor(LocalBackdrop.current))

    // 全局接管解析（正规化）：全局档优先、内联兜底——非槽位表面（内联件）经此吃全局配置
    internal fun specWithGlobal(fallback: SurfaceSpec): SurfaceSpec = config.global ?: fallback

    // 全局接管渲染态：None→透明纯色（适配器场景 = 无色）
    @Composable
    fun surfaceOrGlobal(fallback: SurfaceSpec): SurfaceStyle = resolveSurfaceStyle(specWithGlobal(fallback))
}

// 内联表面快捷解析（正规化后）：全局档优先、内联兜底——全体内联件自动吃全局配置
// （空配置 = 内联纯色 = 现状观感；全局 None = 无色、Solid = 换纯色、渐变/图片全树生效）
@Composable
fun solidStyle(slot: SchemeColorSlot, alpha: Float = 1f): SurfaceStyle =
    LocalSurfaceEngine.current.surfaceOrGlobal(
        SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(slot), alpha)),
    )

// M3 宿主 adapter（正规化后）：全局档优先；全局渐变/图片适配器吃不了 → 回内联纯色
@Composable
fun solidColor(slot: SchemeColorSlot): Color {
    val inline = SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(slot)))
    return when (val f = LocalSurfaceEngine.current.surfaceOrGlobal(inline).fill) {
        is SurfaceFill.Solid -> f.color
        else -> (resolveSurfaceStyle(inline).fill as SurfaceFill.Solid).color
    }
}

// 主题槽位实色（纯内联，不吃全局档）：编辑器色板等「展示主题本身」的场合
@Composable
fun schemeSlotColor(slot: SchemeColorSlot): Color = schemeColor(slot)

// 默认引擎 = 玻璃关（@Preview / 未注入页面 / 恒颗粒表面一律落颗粒包，与旧 surfaceStylePack(false) 同观感）
private val DefaultEngine = SurfaceEngine(glassEnabled = false)

val LocalSurfaceEngine = staticCompositionLocalOf { DefaultEngine }

@Composable
fun rememberSurfaceEngine(glassEnabled: Boolean): SurfaceEngine {
    val config = LocalMaterialConfig.current
    return remember(glassEnabled, config) { SurfaceEngine(glassEnabled, config) }
}
