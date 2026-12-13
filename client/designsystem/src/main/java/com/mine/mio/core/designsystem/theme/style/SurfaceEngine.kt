package com.mine.mio.core.designsystem.theme.style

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
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.glassBorderColor
import com.mine.mio.core.designsystem.theme.glassHazeStyle
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.core.model.SurfaceStyleMode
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
                fill = SurfaceFill.Glass(
                    tint = tint,
                    blurRadius = effect.blurDp.dp,
                    hazeStyle = glassHazeStyle(tint, effect.blurDp.dp, effect.tintAlpha),
                )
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
    val stroke = spec.stroke?.let {
        val color = resolveColorSpec(it.color)
        SurfaceStroke(it.widthDp.dp, color.copy(alpha = color.alpha * it.alpha))
    }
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

// 纯函数合成器（标准材质包配方 × 骨相空间拓扑，与桌面端 composeSurfacePack 严格同构）：
// 内置包与用户自定义包共享同一条编译与合成路径，严禁出现 `if (kit == ... && pack == ...)` 特判。
internal fun composeSurfaceSpec(
    slot: SurfaceSlot,
    pack: SurfacePackRecipe,
    hasGlassBackdrop: Boolean,
    styleKit: MioStyleKit,
): SurfaceSpec {
    val topology = styleKit.topologyFor(slot)
    val allowGlass = pack.baseKind == SurfaceBaseKind.Glass &&
        hasGlassBackdrop &&
        topology.translucency == SurfaceTranslucency.Full
    return buildSurfaceSpecPack(pack, allowGlass = allowGlass)[slot]
        .copy(elevationDp = topology.elevation.dp)
}

internal fun composeSurfaceSpec(
    slot: SurfaceSlot,
    mode: SurfaceStyleMode,
    hasGlassBackdrop: Boolean,
    styleKit: MioStyleKit,
): SurfaceSpec = composeSurfaceSpec(slot, SurfacePackRecipes.forMode(mode), hasGlassBackdrop, styleKit)

// 引擎本体：全局材质包配方与骨相拓扑由 Activity 根注入（rememberSurfaceEngine），采样源逐调用点上报。
@Stable
class SurfaceEngine(
    val activePack: SurfacePackRecipe,
    val styleKit: MioStyleKit = MioStyleKits.Default,
) {
    constructor(
        mode: SurfaceStyleMode,
        styleKit: MioStyleKit = MioStyleKits.Default,
    ) : this(SurfacePackRecipes.forMode(mode), styleKit)

    val mode: SurfaceStyleMode get() = activePack.toSurfaceStyleMode()
    val isGlass: Boolean get() = activePack.baseKind == SurfaceBaseKind.Glass

    // 预编译允许透光与实底兜底两张 13 槽索引表，组合期 O(1) 零分配查询
    private val glassAllowedPack: SurfaceSpecPack = buildSurfaceSpecPack(activePack, allowGlass = true)
    private val opaqueFallbackPack: SurfaceSpecPack = buildSurfaceSpecPack(activePack, allowGlass = false)

    // 槽位解析：纯函数合并标准材质包与骨相槽位拓扑
    internal fun specFor(slot: SurfaceSlot, hasGlassBackdrop: Boolean): SurfaceSpec {
        val topology = styleKit.topologyFor(slot)
        val allowGlass = activePack.baseKind == SurfaceBaseKind.Glass &&
            hasGlassBackdrop &&
            topology.translucency == SurfaceTranslucency.Full
        val pack = if (allowGlass) glassAllowedPack else opaqueFallbackPack
        return pack[slot].copy(elevationDp = topology.elevation.dp)
    }

    // 槽位解析：只解析本槽，不再整包重建；若当前已处于外层毛玻璃气泡内，嵌套槽位降级为轻量半透明玻璃底色，
    // 消除气泡内几十个代码块/详情卡各自重复做实时 hazeBlur 采样导致的滚动 GPU 掉帧。
    @Composable
    fun surface(slot: SurfaceSlot, hazeState: HazeState?): SurfaceStyle {
        val base = resolveSurfaceStyle(specFor(slot, hasGlassBackdrop = hazeState != null))
        if (!LocalInsideGlassSurface.current) return base
        val glass = base.fill as? SurfaceFill.Glass ?: return base
        return base.copy(fill = SurfaceFill.Solid(glass.tint.copy(alpha = NestedGlassTintAlpha)))
    }

    // 槽位解析（环境采样源，D15）：取最近祖先 Backdrop，各作用域各采各的；
    // 深度超 D16 预算的作用域玻璃自动降质感
    @Composable
    fun surface(slot: SurfaceSlot): SurfaceStyle =
        surface(slot, backdropHazeFor(LocalBackdrop.current))
}

// 内联表面快捷解析：主题槽位 → 渲染态样式（全树统一走引擎收口）
@Composable
fun solidStyle(slot: SchemeColorSlot, alpha: Float = 1f): SurfaceStyle =
    resolveSurfaceStyle(SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(slot), alpha)))

// M3 宿主 adapter：槽位纯色 → Color 值（Scaffold containerColor / 渐隐 Brush 等
// 需要「色值」而非 Modifier 的场合）
@Composable
fun solidColor(slot: SchemeColorSlot): Color = resolveColorSpec(ColorSpec.Scheme(slot))

// 默认引擎 = Android 出厂默认质感包（@Preview / 未注入页面保持噪点颗粒 + 描边观感）
private val DefaultEngine = SurfaceEngine(activePack = SurfacePackRecipes.Grain)

// 嵌套玻璃作用域标识：外层气泡已对壁纸执行一次 hazeBlur 时为 true，内部嵌套卡改走半透明底色 + 发丝描边免二次模糊。
val LocalInsideGlassSurface = staticCompositionLocalOf { false }

private const val NestedGlassTintAlpha = 0.48f

val LocalSurfaceEngine = staticCompositionLocalOf { DefaultEngine }

@Composable
fun rememberSurfaceEngine(
    activePack: SurfacePackRecipe,
    styleKit: MioStyleKit = MioStyleKits.Default,
): SurfaceEngine = remember(activePack, styleKit) { SurfaceEngine(activePack, styleKit) }

@Composable
fun rememberSurfaceEngine(
    mode: SurfaceStyleMode,
    styleKit: MioStyleKit = MioStyleKits.Default,
): SurfaceEngine = rememberSurfaceEngine(SurfacePackRecipes.forMode(mode), styleKit)
