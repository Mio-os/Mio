package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ColorScheme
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
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.glassBorderColor
import com.mine.mio.core.designsystem.theme.glassHazeStyle
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import dev.chrisbanes.haze.HazeState

// 表面引擎：玻璃判据唯一居住地（glassEnabled × 采样源在位）+ 槽位寻址 + 单槽解析。
// 调用方只报「哪个槽 + 有无采样源」，不再自拼 glassBlur && hazeState != null 判据。

// 色源解析：Spec 的主题引用 → 组合期实色（缓存 Monolith / LiquidGlass 派生板零帧分配）
@Composable
internal fun resolveColorSpec(spec: ColorSpec): Color = when (spec) {
    is ColorSpec.Scheme -> schemeColor(spec.slot)
    is ColorSpec.Extend -> extendColor(spec.slot)
    ColorSpec.GlassBorder -> glassBorderColor()
    ColorSpec.MonolithBase -> rememberMonolithColors().base
    ColorSpec.MonolithLightShadow -> rememberMonolithColors().lightShadow
    ColorSpec.MonolithDarkShadow -> rememberMonolithColors().darkShadow
    ColorSpec.MonolithRimLight -> rememberMonolithColors().rimLight
    ColorSpec.MonolithRimDark -> rememberMonolithColors().rimDark
    ColorSpec.LiquidGlassCanvas -> rememberLiquidGlassColors().canvas
    ColorSpec.LiquidGlassSheet -> rememberLiquidGlassColors().sheet
    ColorSpec.LiquidGlassCodeBg -> rememberLiquidGlassColors().codeBg
    ColorSpec.LiquidGlassFill -> rememberLiquidGlassColors().glassBg
    ColorSpec.LiquidGlassBorder -> rememberLiquidGlassColors().glassBorder
    ColorSpec.LiquidGlassRimTop -> rememberLiquidGlassColors().rimTop
    ColorSpec.LiquidGlassRimBottom -> rememberLiquidGlassColors().rimBottom
    ColorSpec.LiquidGlassSeparator -> rememberLiquidGlassColors().separator
    ColorSpec.LiquidGlassShadowIslandPrimary -> rememberLiquidGlassColors().shadowIslandPrimary
    ColorSpec.LiquidGlassShadowIslandSecondary -> rememberLiquidGlassColors().shadowIslandSecondary
    ColorSpec.LiquidGlassShadowCard -> rememberLiquidGlassColors().shadowCard
    is ColorSpec.Blend -> lerp(resolveColorSpec(spec.base), resolveColorSpec(spec.overlay), spec.fraction)
    is ColorSpec.Absolute -> Color(spec.argb)
}

@Composable
fun rememberMonolithColors(): MonolithColors {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalDarkMode.current
    return remember(scheme.surfaceContainerHigh, scheme.surfaceContainer, isDark) {
        deriveMonolithColors(scheme.surfaceContainerHigh, scheme.surfaceContainer, isDark)
    }
}

@Composable
fun rememberLiquidGlassColors(): LiquidGlassColors {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalDarkMode.current
    return remember(scheme.surfaceContainer, isDark) {
        deriveLiquidGlassColors(scheme.surfaceContainer, isDark)
    }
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
        SchemeColorSlot.SurfaceContainerLowest -> scheme.surfaceContainerLowest
        SchemeColorSlot.SurfaceContainerLow -> scheme.surfaceContainerLow
        SchemeColorSlot.SurfaceContainerHigh -> scheme.surfaceContainerHigh
        SchemeColorSlot.SurfaceContainerHighest -> scheme.surfaceContainerHighest
        SchemeColorSlot.Primary -> scheme.primary
        SchemeColorSlot.PrimaryContainer -> scheme.primaryContainer
        SchemeColorSlot.SecondaryContainer -> scheme.secondaryContainer
        SchemeColorSlot.TertiaryContainer -> scheme.tertiaryContainer
        SchemeColorSlot.OnTertiaryContainer -> scheme.onTertiaryContainer
        SchemeColorSlot.Error -> scheme.error
        SchemeColorSlot.OutlineVariant -> scheme.outlineVariant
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
                    tintAlpha = effect.tintAlpha,
                )
            }
            is EffectSpec.Grain -> {
                // 颗粒只叠纯色底；渐变/图片底不叠（组合规则裁剪，§3.2）——不报错不吞填充
                val base = (fill as? SurfaceFill.Solid)?.color
                if (base != null) {
                    fill = SurfaceFill.Grain(
                        color = base,
                        brush = rememberBakedGrainBrush(effect.texture, base, effect.alpha),
                        grainAlpha = effect.alpha,
                    )
                }
            }
        }
    }
    val stroke = spec.stroke?.let {
        val color = resolveColorSpec(it.color)
        SurfaceStroke(it.widthDp.dp, color.copy(alpha = color.alpha * it.alpha))
    }
    val outerShadows = spec.outerShadows.map { layer ->
        val c = resolveColorSpec(layer.color)
        SurfaceShadowLayer(
            radius = layer.radiusDp.dp,
            spread = layer.spreadDp.dp,
            offsetX = layer.offsetXDp.dp,
            offsetY = layer.offsetYDp.dp,
            color = c.copy(alpha = c.alpha * layer.alpha),
        )
    }
    val innerShadows = spec.innerShadows.map { layer ->
        val c = resolveColorSpec(layer.color)
        SurfaceShadowLayer(
            radius = layer.radiusDp.dp,
            spread = layer.spreadDp.dp,
            offsetX = layer.offsetXDp.dp,
            offsetY = layer.offsetYDp.dp,
            color = c.copy(alpha = c.alpha * layer.alpha),
        )
    }
    val rimStroke = when (val rim = spec.rimStroke) {
        is RimStrokeSpec.Uniform -> {
            val c = resolveColorSpec(rim.color)
            SurfaceRimStroke.Uniform(rim.widthDp.dp, c.copy(alpha = c.alpha * rim.alpha))
        }
        is RimStrokeSpec.DirectionalBevel -> {
            val lc = resolveColorSpec(rim.lightColor)
            val dc = resolveColorSpec(rim.darkColor)
            SurfaceRimStroke.DirectionalBevel(
                width = rim.widthDp.dp,
                lightColor = lc.copy(alpha = lc.alpha * rim.alpha),
                darkColor = dc.copy(alpha = dc.alpha * rim.alpha),
                angleDeg = rim.angleDeg,
            )
        }
        null -> null
    }
    return SurfaceStyle(
        fill = fill,
        stroke = stroke,
        elevation = spec.elevationDp.dp,
        outerShadows = outerShadows,
        innerShadows = innerShadows,
        rimStroke = rimStroke,
    )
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

private val MonolithCardOuterShadows = listOf(
    ShadowLayerSpec(radiusDp = 15f, offsetXDp = -7f, offsetYDp = -7f, color = ColorSpec.MonolithLightShadow),
    ShadowLayerSpec(radiusDp = 15f, offsetXDp = 7f, offsetYDp = 7f, color = ColorSpec.MonolithDarkShadow),
)
private val MonolithSmallOuterShadows = listOf(
    ShadowLayerSpec(radiusDp = 9f, offsetXDp = -4f, offsetYDp = -4f, color = ColorSpec.MonolithLightShadow),
    ShadowLayerSpec(radiusDp = 9f, offsetXDp = 4f, offsetYDp = 4f, color = ColorSpec.MonolithDarkShadow),
)
private val MonolithFloatOuterShadows = listOf(
    ShadowLayerSpec(radiusDp = 20f, offsetXDp = -9f, offsetYDp = -9f, color = ColorSpec.MonolithLightShadow),
    ShadowLayerSpec(radiusDp = 20f, offsetXDp = 9f, offsetYDp = 9f, color = ColorSpec.MonolithDarkShadow),
)
private val MonolithInsetShadows = listOf(
    ShadowLayerSpec(radiusDp = 9f, offsetXDp = 4f, offsetYDp = 4f, color = ColorSpec.MonolithDarkShadow),
    ShadowLayerSpec(radiusDp = 9f, offsetXDp = -4f, offsetYDp = -4f, color = ColorSpec.MonolithLightShadow),
)
private val LiquidGlassIslandOuterShadows = listOf(
    ShadowLayerSpec(radiusDp = 18f, offsetYDp = 4f, color = ColorSpec.LiquidGlassShadowIslandPrimary),
    ShadowLayerSpec(radiusDp = 2f, offsetYDp = 1f, color = ColorSpec.LiquidGlassShadowIslandSecondary),
)
private val LiquidGlassIslandInnerShadows = listOf(
    ShadowLayerSpec(radiusDp = 1f, offsetYDp = 0.75f, color = ColorSpec.LiquidGlassRimTop),
    ShadowLayerSpec(radiusDp = 0.75f, offsetYDp = -0.5f, color = ColorSpec.LiquidGlassRimBottom),
)
private val LiquidGlassCardOuterShadows = listOf(
    ShadowLayerSpec(radiusDp = 2f, offsetYDp = 1f, color = ColorSpec.LiquidGlassShadowCard),
)

/**
 * 单基底声明式光学配置表：将阴影高度映射、画布/容器/分割线语义色源与用户气泡对比色规则统一表驱动化，
 * 使 `SurfaceEngine` 彻底消除 `when (activePack.baseKind)` 硬编码分支。
 */
private data class BaseOpticalDescriptor(
    val pageCanvasColor: ColorSpec? = null,
    val cardContainerColor: ColorSpec? = null,
    val insetContainerColor: ColorSpec? = null,
    val dialogContainerColor: ColorSpec? = null,
    val dividerColor: ColorSpec? = null,
    val badgeContentColor: ColorSpec? = null,
    val hasEtchedGroovePalette: Boolean = false,
    val userBubbleNeutralOnSurface: Boolean = false,
    val applyElevation: (SurfaceSpec, SurfacePackRecipe, SurfaceElevation) -> SurfaceSpec = { spec, _, elevation ->
        spec.copy(elevationDp = elevation.dp)
    },
)

private val MonolithOpticalDescriptor = BaseOpticalDescriptor(
    pageCanvasColor = ColorSpec.MonolithBase,
    cardContainerColor = ColorSpec.MonolithBase,
    insetContainerColor = ColorSpec.MonolithBase,
    dialogContainerColor = ColorSpec.MonolithBase,
    dividerColor = null,
    hasEtchedGroovePalette = true,
    userBubbleNeutralOnSurface = true,
    applyElevation = { baseSpec, pack, elevation ->
        val hasBevel = pack.borderOpacity > 0.01f
        val raisedBevel = if (hasBevel) {
            RimStrokeSpec.DirectionalBevel(
                widthDp = 1f,
                lightColor = ColorSpec.MonolithRimLight,
                darkColor = ColorSpec.MonolithRimDark,
                alpha = pack.borderOpacity,
            )
        } else {
            null
        }
        val insetBevel = if (hasBevel) {
            RimStrokeSpec.DirectionalBevel(
                widthDp = 1f,
                lightColor = ColorSpec.MonolithRimDark,
                darkColor = ColorSpec.MonolithRimLight,
                alpha = pack.borderOpacity,
            )
        } else {
            null
        }
        when (elevation) {
            SurfaceElevation.None -> baseSpec.copy(elevationDp = 0f)
            SurfaceElevation.Inset -> baseSpec.copy(
                elevationDp = 0f,
                innerShadows = MonolithInsetShadows,
                rimStroke = insetBevel,
            )
            SurfaceElevation.Card -> baseSpec.copy(
                elevationDp = 0f,
                outerShadows = MonolithCardOuterShadows,
                rimStroke = raisedBevel,
            )
            SurfaceElevation.Pill, SurfaceElevation.Raised -> baseSpec.copy(
                elevationDp = 0f,
                outerShadows = MonolithSmallOuterShadows,
                rimStroke = raisedBevel,
            )
            SurfaceElevation.FloatingBar -> baseSpec.copy(
                elevationDp = 0f,
                outerShadows = MonolithFloatOuterShadows,
                rimStroke = raisedBevel,
            )
        }
    },
)

private val LiquidGlassOpticalDescriptor = BaseOpticalDescriptor(
    pageCanvasColor = ColorSpec.LiquidGlassCanvas,
    cardContainerColor = ColorSpec.LiquidGlassSheet,
    insetContainerColor = ColorSpec.LiquidGlassCodeBg,
    dialogContainerColor = ColorSpec.LiquidGlassSheet,
    dividerColor = ColorSpec.LiquidGlassSeparator,
    userBubbleNeutralOnSurface = false,
    applyElevation = { baseSpec, _, elevation ->
        when (elevation) {
            SurfaceElevation.None, SurfaceElevation.Inset -> baseSpec.copy(elevationDp = 0f)
            SurfaceElevation.Card -> baseSpec.copy(
                elevationDp = 0f,
                outerShadows = LiquidGlassCardOuterShadows,
            )
            SurfaceElevation.Pill, SurfaceElevation.Raised, SurfaceElevation.FloatingBar -> baseSpec.copy(
                elevationDp = 0f,
                outerShadows = LiquidGlassIslandOuterShadows,
                innerShadows = LiquidGlassIslandInnerShadows,
            )
        }
    },
)

private val TonalOpticalDescriptor = BaseOpticalDescriptor(
    pageCanvasColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow),
    cardContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLowest),
    insetContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer),
    dialogContainerColor = ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
    dividerColor = ColorSpec.Scheme(SchemeColorSlot.OutlineVariant),
    badgeContentColor = ColorSpec.Scheme(SchemeColorSlot.OnTertiaryContainer),
)

private val StandardOpticalDescriptor = BaseOpticalDescriptor()

private val BASE_OPTICAL_DESCRIPTORS: Map<SurfaceBaseKind, BaseOpticalDescriptor> = mapOf(
    SurfaceBaseKind.Solid to StandardOpticalDescriptor,
    SurfaceBaseKind.Grain to StandardOpticalDescriptor,
    SurfaceBaseKind.Glass to StandardOpticalDescriptor,
    SurfaceBaseKind.Monolith to MonolithOpticalDescriptor,
    SurfaceBaseKind.LiquidGlass to LiquidGlassOpticalDescriptor,
    SurfaceBaseKind.Tonal to TonalOpticalDescriptor,
)

private fun opticalDescriptorFor(kind: SurfaceBaseKind): BaseOpticalDescriptor =
    BASE_OPTICAL_DESCRIPTORS[kind] ?: StandardOpticalDescriptor

private fun applyOpticalChannels(
    baseSpec: SurfaceSpec,
    pack: SurfacePackRecipe,
    elevation: SurfaceElevation,
): SurfaceSpec = opticalDescriptorFor(pack.baseKind).applyElevation(baseSpec, pack, elevation)

// 纯函数合成器（标准材质包配方 × 骨相空间拓扑，与桌面端 composeSurfacePack 严格同构）：
// 内置包与用户自定义包共享同一条编译与合成路径，严禁出现 `if (kit == ... && pack == ...)` 特判。
internal fun composeSurfaceSpec(
    slot: SurfaceSlot,
    pack: SurfacePackRecipe,
    hasGlassBackdrop: Boolean,
    styleKit: MioStyleKit,
): SurfaceSpec {
    val topology = styleKit.topologyFor(slot)
    val allowGlass = pack.baseKind.supportsBlur &&
        hasGlassBackdrop &&
        topology.translucency == SurfaceTranslucency.Full
    return applyOpticalChannels(
        baseSpec = buildSurfaceSpecPack(pack, allowGlass = allowGlass)[slot],
        pack = pack,
        elevation = topology.elevation,
    )
}

// 引擎本体：全局材质包配方与骨相拓扑由 Activity 根注入（rememberSurfaceEngine），采样源逐调用点上报。
@Stable
class SurfaceEngine(
    val activePack: SurfacePackRecipe,
    val styleKit: MioStyleKit = MioStyleKits.Default,
) {
    private val descriptor: BaseOpticalDescriptor = opticalDescriptorFor(activePack.baseKind)

    val isGlass: Boolean
        get() = activePack.baseKind.supportsBlur

    /** 声明式能力引脚：悬浮顶/底导航轨是否启用无色光学水晶折射透镜（常规磨砂玻璃不误入透镜折射）。 */
    val usesChromaticNavLens: Boolean
        get() = activePack.baseKind.usesChromaticNavLens

    /** 声明式导航轨透光判据：仅在支持模糊的材质基底叠加实时内容穿行骨相（Route A）时启用玻璃导航轨。 */
    val navUsesGlass: Boolean
        get() = isGlass && styleKit.chromeBlurTarget == ChromeBlurTarget.LiveContent

    /** 声明式导航轨水滴透镜判据：凡导航轨启用玻璃且材质具备光学折射透镜引脚，均启用三层放大镜与鼓胀物理。 */
    val navUsesChromaticLens: Boolean
        get() = navUsesGlass && usesChromaticNavLens

    val isMonolith: Boolean
        get() = activePack.baseKind.locksFullOpacity && activePack.baseKind.suspendsWallpaper

    /** 标准 CPU 插槽能力位：当前材质基底是否要求暂挂自定义图片/渐变壁纸（业务只读此位，严禁按风格名分支）。 */
    val suspendsWallpaper: Boolean
        get() = activePack.baseKind.suspendsWallpaper

    // 预编译允许透光与实底兜底两张 21 槽索引表，组合期 O(1) 零分配查询
    private val glassAllowedPack: SurfaceSpecPack = buildSurfaceSpecPack(activePack, allowGlass = true)
    private val opaqueFallbackPack: SurfaceSpecPack = buildSurfaceSpecPack(activePack, allowGlass = false)

    /** 标准 CPU 插槽能力位：用户气泡是否以主题强调色（primary）实底填充（零风格名分支，未来自定义 CPU 包自动生效）。 */
    val userBubbleUsesPrimaryFill: Boolean =
        (opaqueFallbackPack[SurfaceSlot.UserBubble].fill as? FillSpec.Solid)?.color ==
            ColorSpec.Scheme(SchemeColorSlot.Primary)

    // 槽位解析：纯函数合并标准材质包与骨相槽位拓扑
    internal fun specFor(slot: SurfaceSlot, hasGlassBackdrop: Boolean): SurfaceSpec {
        val topology = styleKit.topologyFor(slot)
        val allowGlass = isGlass &&
            hasGlassBackdrop &&
            topology.translucency == SurfaceTranslucency.Full
        val pack = if (allowGlass) glassAllowedPack else opaqueFallbackPack
        return applyOpticalChannels(
            baseSpec = pack[slot],
            pack = activePack,
            elevation = topology.elevation,
        )
    }

    /** 按当前材质描述符与表面显隐状态返回用户气泡正文对比色（关气泡外壳统一回退 onSurface 避免浅底白字）。 */
    @Composable
    fun userBubbleContentColor(surfaceVisible: Boolean = true): Color {
        if (!surfaceVisible) return MaterialTheme.colorScheme.onSurface
        return when {
            userBubbleUsesPrimaryFill -> MaterialTheme.colorScheme.onPrimary
            descriptor.userBubbleNeutralOnSurface -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onPrimaryContainer
        }
    }

    /** 按当前用户气泡底色提供高对比文本选区高亮与手柄色（强调色实底上反转为 onPrimary，防止同色隐身）。 */
    @Composable
    fun userBubbleTextSelectionColors(surfaceVisible: Boolean = true): TextSelectionColors =
        resolveBubbleTextSelectionColors(
            colorScheme = MaterialTheme.colorScheme,
            usesPrimaryFill = surfaceVisible && userBubbleUsesPrimaryFill,
        )

    /** 当前材质描述符声明的页面画布底色。 */
    @Composable
    fun pageCanvasColor(fallback: Color): Color =
        descriptor.pageCanvasColor?.let { resolveColorSpec(it) } ?: fallback

    /** 标准卡片/预览容器底色（供需取纯色值的宿主组件消费，零风格名分支）。 */
    @Composable
    fun cardContainerColor(fallback: Color): Color =
        descriptor.cardContainerColor?.let { resolveColorSpec(it) } ?: fallback

    /** 标准内嵌槽/填底输入框底色（供输入框、非选中芯片等消费）。 */
    @Composable
    fun insetContainerColor(fallback: Color): Color =
        descriptor.insetContainerColor?.let { resolveColorSpec(it) } ?: fallback

    /** 标准弹窗/底抽屉容器底色（供 `ModalBottomSheet` / `AlertDialog` 等宿主消费）。 */
    @Composable
    fun dialogContainerColor(fallback: Color): Color =
        descriptor.dialogContainerColor?.let { resolveColorSpec(it) } ?: fallback

    /** 标准分割线/发丝线色值（按当前材质描述符自适应）。 */
    @Composable
    fun dividerColor(fallback: Color): Color =
        descriptor.dividerColor?.let { resolveColorSpec(it) }
            ?: if (descriptor.hasEtchedGroovePalette) rememberMonolithColors().etchDark else fallback

    /** 标准徽标文字前景色（Tonal 对齐 TertiaryContainer 底色使用 onTertiaryContainer，其余基底保留调用方默认色）。 */
    @Composable
    fun badgeContentColor(fallback: Color): Color =
        descriptor.badgeContentColor?.let { resolveColorSpec(it) } ?: fallback

    /** 双线蚀刻凹槽配色对 `(darkGroove, lightHighlight)`（任意骨相与材质包混搭时均提供声明式兜底）。 */
    @Composable
    fun etchedDividerColors(
        fallbackDark: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        fallbackLight: Color = MaterialTheme.colorScheme.surfaceBright.copy(alpha = 0.45f),
    ): Pair<Color, Color> = if (descriptor.hasEtchedGroovePalette) {
        val mono = rememberMonolithColors()
        mono.etchDark to mono.etchLight
    } else {
        dividerColor(fallbackDark) to fallbackLight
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

// 默认引擎 = 沉浸玻璃兜底（与 SurfacePackRecipes.DEFAULT_ID 保持一致）
private val DefaultEngine = SurfaceEngine(
    activePack = SurfacePackRecipes.Glass,
    styleKit = MioStyleKits.Default,
)

// 嵌套玻璃作用域标识：外层气泡已对壁纸执行一次 hazeBlur 时为 true，内部嵌套卡改走半透明底色 + 发丝描边免二次模糊。
val LocalInsideGlassSurface = staticCompositionLocalOf { false }

private const val NestedGlassTintAlpha = 0.48f
private const val PrimaryFillSelectionBgAlpha = 0.32f
private const val DefaultSelectionBgAlpha = 0.40f

/** 纯函数选区色派生：强调色实底容器使用高对比 onPrimary 手柄与半透选区底，中性容器沿用 primary。 */
fun resolveBubbleTextSelectionColors(
    colorScheme: ColorScheme,
    usesPrimaryFill: Boolean,
): TextSelectionColors = if (usesPrimaryFill) {
    TextSelectionColors(
        handleColor = colorScheme.onPrimary,
        backgroundColor = colorScheme.onPrimary.copy(alpha = PrimaryFillSelectionBgAlpha),
    )
} else {
    TextSelectionColors(
        handleColor = colorScheme.primary,
        backgroundColor = colorScheme.primary.copy(alpha = DefaultSelectionBgAlpha),
    )
}

val LocalSurfaceEngine = staticCompositionLocalOf { DefaultEngine }

@Composable
fun rememberSurfaceEngine(
    activePack: SurfacePackRecipe,
    styleKit: MioStyleKit = MioStyleKits.Default,
): SurfaceEngine = remember(activePack, styleKit) { SurfaceEngine(activePack, styleKit) }
