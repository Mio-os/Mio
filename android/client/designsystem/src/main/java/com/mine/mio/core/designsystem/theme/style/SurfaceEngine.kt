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
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import com.mine.mio.core.designsystem.theme.glassBorderColor
import com.mine.mio.core.designsystem.theme.glassHazeStyle
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState

// 通用表面引擎（内核零具体风格包色表、零静默兜底与零二次变换）：
// 消费 StyleResolver 产出的 ResolvedStylePack，提供 21 槽按需解析、嵌套毛玻璃零二次模糊降级与非空宿主语义色通道。

@Composable
internal fun resolveColorSpec(
    spec: ColorSpec,
    namedColors: Map<String, Color> = emptyMap(),
    packId: String = "<unknown>",
): Color = when (spec) {
    is ColorSpec.Scheme -> schemeColor(spec.slot)
    is ColorSpec.Extend -> extendColor(spec.slot)
    ColorSpec.GlassBorder -> glassBorderColor()
    is ColorSpec.Blend -> lerp(
        resolveColorSpec(spec.base, namedColors, packId),
        resolveColorSpec(spec.overlay, namedColors, packId),
        spec.fraction,
    )
    is ColorSpec.WithAlpha -> resolveColorSpec(spec.color, namedColors, packId).let { base ->
        base.copy(alpha = base.alpha * spec.alpha)
    }
    is ColorSpec.Named -> namedColors[spec.key]
        ?: error("Missing named color '${spec.key}' in StylePack '$packId'")
    is ColorSpec.Absolute -> Color(spec.argb)
}

@Composable
private fun schemeColor(slot: SchemeColorSlot): Color {
    val scheme = MaterialTheme.styleColors.colorScheme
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
        SchemeColorSlot.OnPrimaryContainer -> scheme.onPrimaryContainer
        SchemeColorSlot.SecondaryContainer -> scheme.secondaryContainer
        SchemeColorSlot.OnSecondaryContainer -> scheme.onSecondaryContainer
        SchemeColorSlot.TertiaryContainer -> scheme.tertiaryContainer
        SchemeColorSlot.OnTertiaryContainer -> scheme.onTertiaryContainer
        SchemeColorSlot.Error -> scheme.error
        SchemeColorSlot.Outline -> scheme.outline
        SchemeColorSlot.OutlineVariant -> scheme.outlineVariant
    }
}

@Composable
private fun extendColor(slot: ExtendColorSlot): Color {
    val extend = MaterialTheme.styleColors.extendColors
    return when (slot) {
        ExtendColorSlot.Green1 -> extend.green1
        ExtendColorSlot.Green2 -> extend.green2
        ExtendColorSlot.Red1 -> extend.red1
        ExtendColorSlot.Red2 -> extend.red2
    }
}

/** 单表面解析：配置态 [SurfaceSpec] → 渲染态 [SurfaceStyle]（透传可选 `customModifier` 钩子）。 */
@Composable
fun resolveSurfaceStyle(
    spec: SurfaceSpec,
    namedColors: Map<String, Color> = emptyMap(),
    packId: String = "<unknown>",
): SurfaceStyle {
    var fill: SurfaceFill = SurfaceFill.Solid(Color.Transparent)
    when (val f = spec.fill) {
        FillSpec.None -> {}
        is FillSpec.Solid -> fill = SurfaceFill.Solid(resolveColorSpec(f.color, namedColors, packId).copy(alpha = f.alpha))
        is FillSpec.Gradient -> fill = SurfaceFill.Gradient(
            colors = f.colors.map { resolveColorSpec(it, namedColors, packId) },
            stops = f.stops.takeIf { it.isNotEmpty() },
            angleDeg = f.angleDeg,
        )
        is FillSpec.Image -> fill = resolveImageFill(f, namedColors, packId)
    }
    for (effect in spec.effects) {
        when (effect) {
            is EffectSpec.Glass -> {
                val tint = resolveColorSpec(effect.tint, namedColors, packId)
                fill = SurfaceFill.Glass(
                    tint = tint,
                    blurRadius = effect.blurDp.dp,
                    hazeStyle = glassHazeStyle(tint, effect.blurDp.dp, effect.tintAlpha),
                    tintAlpha = effect.tintAlpha,
                )
            }
            is EffectSpec.Grain -> {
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
        val color = resolveColorSpec(it.color, namedColors, packId)
        SurfaceStroke(it.widthDp.dp, color.copy(alpha = color.alpha * it.alpha))
    }
    val outerShadows = spec.outerShadows.map { layer ->
        val c = resolveColorSpec(layer.color, namedColors, packId)
        SurfaceShadowLayer(
            radius = layer.radiusDp.dp,
            spread = layer.spreadDp.dp,
            offsetX = layer.offsetXDp.dp,
            offsetY = layer.offsetYDp.dp,
            color = c.copy(alpha = c.alpha * layer.alpha),
        )
    }
    val innerShadows = spec.innerShadows.map { layer ->
        val c = resolveColorSpec(layer.color, namedColors, packId)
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
            val c = resolveColorSpec(rim.color, namedColors, packId)
            SurfaceRimStroke.Uniform(rim.widthDp.dp, c.copy(alpha = c.alpha * rim.alpha))
        }
        is RimStrokeSpec.DirectionalBevel -> {
            val lc = resolveColorSpec(rim.lightColor, namedColors, packId)
            val dc = resolveColorSpec(rim.darkColor, namedColors, packId)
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
        customModifier = spec.customModifier,
    )
}

@Composable
private fun resolveImageFill(
    spec: FillSpec.Image,
    namedColors: Map<String, Color>,
    packId: String,
): SurfaceFill.Image {
    val painter = when (val source = spec.source) {
        is ImageSource.Uri -> rememberAsyncImagePainter(source.value)
        is ImageSource.Resource -> rememberAsyncImagePainter(source.resId)
    }
    val state by painter.state.collectAsState()
    return SurfaceFill.Image(
        painter = painter,
        fit = spec.fit,
        overlayColor = resolveColorSpec(ColorSpec.Scheme(SchemeColorSlot.Background), namedColors, packId),
        overlayAlpha = spec.overlayAlpha,
        ready = state is AsyncImagePainter.State.Success,
        placeholderScrimColor = MaterialTheme.styleColors.colorScheme.scrim,
    )
}

/**
 * 通用表面引擎：直接由 [ResolvedStylePack] 驱动，零默认引擎实例、零二次变换、零语义色 fallback 参数。
 */
@Stable
class SurfaceEngine(
    val resolved: ResolvedStylePack,
) {
    private val semantics: CompiledSurfaceSemantics get() = resolved.compiledSurface.semantics
    private val namedColors: Map<String, Color> get() = resolved.colors.namedColors

    val stylePack: StylePack get() = resolved.pack
    val styleKit: StylePack get() = resolved.pack

    val isGlass: Boolean
        get() = semantics.supportsGlass && resolved.allowGlass

    /** 声明式模糊能力引脚：仅在风格包支持毛玻璃且运行时允许模糊时为 true（不支持模糊的风格包或关闭毛玻璃时为 false）。 */
    val allowsBlur: Boolean
        get() = isGlass

    /** 通用静态背景预模糊半径（dp），供 `PageBackdrop` 直接消费。 */
    val staticBackdropBlurDp: Float
        get() = semantics.staticBackdropBlurDp

    /** 声明式能力引脚：悬浮顶/底导航轨是否启用光学水晶折射透镜。 */
    val usesChromaticNavLens: Boolean
        get() = semantics.usesChromaticNavLens

    /** 声明式导航轨透光判据：仅支持模糊且骨相为实时内容穿行（Route A）时启用玻璃导航轨。 */
    val navUsesGlass: Boolean
        get() = isGlass && stylePack.chromeBlurTarget == ChromeBlurTarget.LiveContent

    /**
     * 声明式导航轨水滴透镜判据（供 `:client:stylepacks` 导航表面原语消费；
     * 业务层直读由 `styleSocketGate` S2 静态门禁强拦）。
     */
    val navUsesChromaticLens: Boolean
        get() = navUsesGlass && usesChromaticNavLens

    /** 标准能力引脚：当前 OS 风格包是否声明支持自定义壁纸。 */
    val supportsWallpaper: Boolean
        get() = packSupportsCapability(stylePack, StyleCapability.Wallpaper)

    /** 标准能力引脚：当前 OS 风格包是否声明支持字色/墨水包。 */
    val supportsInkPack: Boolean
        get() = packSupportsCapability(stylePack, StyleCapability.InkPack)

    /** 单源解析当前 OS 自治布尔设置项（未在 schema 声明恒返 `false`）。 */
    fun boolSetting(key: String): Boolean =
        resolveStyleBoolSetting(resolved.pack, resolved.sanitizedTuning, key)

    /** 标准能力引脚：用户气泡是否以主题强调色（primary）实底填充。 */
    val userBubbleUsesPrimaryFill: Boolean =
        (resolved.compiledSurface.opaqueFallbackSlots[SurfaceSlot.UserBubble].fill as? FillSpec.Solid)?.color ==
            ColorSpec.Scheme(SchemeColorSlot.Primary)

    internal fun specFor(slot: SurfaceSlot, hasGlassBackdrop: Boolean): SurfaceSpec {
        val pack = if (isGlass && hasGlassBackdrop) {
            resolved.compiledSurface.glassAllowedSlots
        } else {
            resolved.compiledSurface.opaqueFallbackSlots
        }
        return pack[slot]
    }

    @Composable
    fun userBubbleContentColor(surfaceVisible: Boolean = true): Color {
        val scheme = MaterialTheme.styleColors.colorScheme
        if (!surfaceVisible) return scheme.onSurface
        return when {
            userBubbleUsesPrimaryFill -> scheme.onPrimary
            semantics.userBubbleNeutralOnSurface -> scheme.onSurface
            else -> scheme.onPrimaryContainer
        }
    }

    @Composable
    fun userBubbleTextSelectionColors(surfaceVisible: Boolean = true): TextSelectionColors =
        resolveBubbleTextSelectionColors(
            colorScheme = MaterialTheme.styleColors.colorScheme,
            usesPrimaryFill = surfaceVisible && userBubbleUsesPrimaryFill,
        )

    @Composable
    fun pageCanvasColor(): Color = resolveColorSpec(semantics.pageCanvasColor, namedColors, stylePack.id)

    @Composable
    fun cardContainerColor(): Color = resolveColorSpec(semantics.cardContainerColor, namedColors, stylePack.id)

    @Composable
    fun insetContainerColor(): Color = resolveColorSpec(semantics.insetContainerColor, namedColors, stylePack.id)

    @Composable
    fun dialogContainerColor(): Color = resolveColorSpec(semantics.dialogContainerColor, namedColors, stylePack.id)

    @Composable
    fun dividerColor(): Color = resolveColorSpec(semantics.dividerColor, namedColors, stylePack.id)

    @Composable
    fun badgeContentColor(): Color = resolveColorSpec(semantics.badgeContentColor, namedColors, stylePack.id)

    @Composable
    fun etchedDividerColors(): Pair<Color, Color> =
        resolveColorSpec(semantics.etchedDividerDark, namedColors, stylePack.id) to
            resolveColorSpec(semantics.etchedDividerLight, namedColors, stylePack.id)

    @Composable
    fun selectedCardContentColor(): Color =
        resolveColorSpec(semantics.selectedCardContentColor, namedColors, stylePack.id)

    @Composable
    fun fieldContainerColor(): Color =
        resolveColorSpec(semantics.fieldContainerColor, namedColors, stylePack.id)

    @Composable
    fun fieldBorderColor(): Color =
        resolveColorSpec(semantics.fieldBorderColor, namedColors, stylePack.id)

    @Composable
    fun fieldFocusedBorderColor(): Color =
        resolveColorSpec(semantics.fieldFocusedBorderColor, namedColors, stylePack.id)

    @Composable
    fun fieldReadOnlyBorderColor(): Color =
        resolveColorSpec(semantics.fieldReadOnlyBorderColor, namedColors, stylePack.id)

    /** 槽位解析：外层已在毛玻璃气泡内时，嵌套槽位降级为轻量半透明 Solid，禁止二次 hazeBlur。 */
    @Composable
    fun surface(slot: SurfaceSlot, hazeState: HazeState?): SurfaceStyle {
        val base = resolveSurfaceStyle(
            spec = specFor(slot, hasGlassBackdrop = hazeState != null),
            namedColors = namedColors,
            packId = stylePack.id,
        )
        if (!LocalInsideGlassSurface.current) return base
        val glass = base.fill as? SurfaceFill.Glass ?: return base
        return base.copy(fill = SurfaceFill.Solid(glass.tint.copy(alpha = NestedGlassTintAlpha)))
    }

    @Composable
    fun surface(slot: SurfaceSlot): SurfaceStyle =
        surface(slot, backdropHazeFor(LocalBackdrop.current))
}

@Composable
fun solidColor(slot: SchemeColorSlot): Color = resolveColorSpec(ColorSpec.Scheme(slot))

val LocalInsideGlassSurface = staticCompositionLocalOf { false }

private const val NestedGlassTintAlpha = 0.48f
private const val PrimaryFillSelectionBgAlpha = 0.32f
private const val DefaultSelectionBgAlpha = 0.40f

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

val LocalSurfaceEngine = staticCompositionLocalOf<SurfaceEngine> {
    error("No SurfaceEngine provided. Wrap UI in ProvideMioStyleHost.")
}

@Composable
fun rememberSurfaceEngine(resolved: ResolvedStylePack): SurfaceEngine =
    remember(resolved) { SurfaceEngine(resolved) }
