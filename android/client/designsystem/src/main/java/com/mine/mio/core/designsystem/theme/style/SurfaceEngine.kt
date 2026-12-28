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
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.PresetThemes
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.glassBorderColor
import com.mine.mio.core.designsystem.theme.glassHazeStyle
import com.mine.mio.core.designsystem.theme.lightExtendColors
import com.mine.mio.core.model.StyleTuningValue
import dev.chrisbanes.haze.HazeState

// 通用表面引擎（内核零具体风格包色表或基底硬编码）：
// 消费 StyleResolver 产出的 ResolvedStylePack，提供 21 槽按需解析、嵌套毛玻璃零二次模糊降级与通用宿主色通道。

@Composable
internal fun resolveColorSpec(
    spec: ColorSpec,
    namedColors: Map<String, Color> = emptyMap(),
): Color = when (spec) {
    is ColorSpec.Scheme -> schemeColor(spec.slot)
    is ColorSpec.Extend -> extendColor(spec.slot)
    ColorSpec.GlassBorder -> glassBorderColor()
    is ColorSpec.Blend -> lerp(
        resolveColorSpec(spec.base, namedColors),
        resolveColorSpec(spec.overlay, namedColors),
        spec.fraction,
    )
    is ColorSpec.Named -> namedColors[spec.key] ?: resolveColorSpec(spec.fallback, namedColors)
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

/** 单表面解析：配置态 [SurfaceSpec] → 渲染态 [SurfaceStyle]（透传可选 `customModifier` 钩子）。 */
@Composable
fun resolveSurfaceStyle(
    spec: SurfaceSpec,
    namedColors: Map<String, Color> = emptyMap(),
): SurfaceStyle {
    var fill: SurfaceFill = SurfaceFill.Solid(Color.Transparent)
    when (val f = spec.fill) {
        FillSpec.None -> {}
        is FillSpec.Solid -> fill = SurfaceFill.Solid(resolveColorSpec(f.color, namedColors).copy(alpha = f.alpha))
        is FillSpec.Gradient -> fill = SurfaceFill.Gradient(
            colors = f.colors.map { resolveColorSpec(it, namedColors) },
            stops = f.stops.takeIf { it.isNotEmpty() },
            angleDeg = f.angleDeg,
        )
        is FillSpec.Image -> fill = resolveImageFill(f, namedColors)
    }
    for (effect in spec.effects) {
        when (effect) {
            is EffectSpec.Glass -> {
                val tint = resolveColorSpec(effect.tint, namedColors)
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
        val color = resolveColorSpec(it.color, namedColors)
        SurfaceStroke(it.widthDp.dp, color.copy(alpha = color.alpha * it.alpha))
    }
    val outerShadows = spec.outerShadows.map { layer ->
        val c = resolveColorSpec(layer.color, namedColors)
        SurfaceShadowLayer(
            radius = layer.radiusDp.dp,
            spread = layer.spreadDp.dp,
            offsetX = layer.offsetXDp.dp,
            offsetY = layer.offsetYDp.dp,
            color = c.copy(alpha = c.alpha * layer.alpha),
        )
    }
    val innerShadows = spec.innerShadows.map { layer ->
        val c = resolveColorSpec(layer.color, namedColors)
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
            val c = resolveColorSpec(rim.color, namedColors)
            SurfaceRimStroke.Uniform(rim.widthDp.dp, c.copy(alpha = c.alpha * rim.alpha))
        }
        is RimStrokeSpec.DirectionalBevel -> {
            val lc = resolveColorSpec(rim.lightColor, namedColors)
            val dc = resolveColorSpec(rim.darkColor, namedColors)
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
): SurfaceFill.Image {
    val painter = when (val source = spec.source) {
        is ImageSource.Uri -> rememberAsyncImagePainter(source.value)
        is ImageSource.Resource -> rememberAsyncImagePainter(source.resId)
    }
    val state by painter.state.collectAsState()
    return SurfaceFill.Image(
        painter = painter,
        fit = spec.fit,
        overlayColor = resolveColorSpec(ColorSpec.Scheme(SchemeColorSlot.Background), namedColors),
        overlayAlpha = spec.overlayAlpha,
        ready = state is AsyncImagePainter.State.Success,
    )
}

/**
 * 通用表面引擎：直接由 [ResolvedStylePack] 驱动，彻底移除所有具体风格基底枚举分支。
 */
@Stable
class SurfaceEngine(
    val resolved: ResolvedStylePack,
) {
    private val semantics: CompiledSurfaceSemantics get() = resolved.compiledSurface.semantics
    private val namedColors: Map<String, Color> get() = resolved.palette.namedColors

    val stylePack: StylePack get() = resolved.pack
    val styleKit: StylePack get() = resolved.pack

    val isGlass: Boolean
        get() = semantics.supportsGlass && resolved.allowGlass

    /** 通用静态背景预模糊半径（dp），供 `PageBackdrop` 直接消费（严禁直读旧 `activePack.blurPx`）。 */
    val staticBackdropBlurDp: Float
        get() = semantics.staticBackdropBlurDp

    /** 声明式能力引脚：悬浮顶/底导航轨是否启用光学水晶折射透镜。 */
    val usesChromaticNavLens: Boolean
        get() = semantics.usesChromaticNavLens

    /** 声明式导航轨透光判据：仅支持模糊且骨相为实时内容穿行（Route A）时启用玻璃导航轨。 */
    val navUsesGlass: Boolean
        get() = isGlass && stylePack.chromeBlurTarget == ChromeBlurTarget.LiveContent

    /** 声明式导航轨水滴透镜判据（仅限 designsystem 内部 LiquidGlassPack 与导航表面原语消费，禁止业务层直读）。 */
    internal val navUsesChromaticLens: Boolean
        get() = navUsesGlass && usesChromaticNavLens

    /** 标准能力引脚：当前风格包是否声明暂挂壁纸展示。 */
    val suspendsWallpaper: Boolean
        get() = stylePack.suspensions.suspendWallpaper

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
        if (!surfaceVisible) return MaterialTheme.colorScheme.onSurface
        return when {
            userBubbleUsesPrimaryFill -> MaterialTheme.colorScheme.onPrimary
            semantics.userBubbleNeutralOnSurface -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onPrimaryContainer
        }
    }

    @Composable
    fun userBubbleTextSelectionColors(surfaceVisible: Boolean = true): TextSelectionColors =
        resolveBubbleTextSelectionColors(
            colorScheme = MaterialTheme.colorScheme,
            usesPrimaryFill = surfaceVisible && userBubbleUsesPrimaryFill,
        )

    @Composable
    fun pageCanvasColor(fallback: Color): Color =
        semantics.pageCanvasColor?.let { resolveColorSpec(it, namedColors) } ?: fallback

    @Composable
    fun cardContainerColor(fallback: Color): Color =
        semantics.cardContainerColor?.let { resolveColorSpec(it, namedColors) } ?: fallback

    @Composable
    fun insetContainerColor(fallback: Color): Color =
        semantics.insetContainerColor?.let { resolveColorSpec(it, namedColors) } ?: fallback

    @Composable
    fun dialogContainerColor(fallback: Color): Color =
        semantics.dialogContainerColor?.let { resolveColorSpec(it, namedColors) } ?: fallback

    @Composable
    fun dividerColor(fallback: Color): Color =
        semantics.dividerColor?.let { resolveColorSpec(it, namedColors) } ?: fallback

    @Composable
    fun badgeContentColor(fallback: Color): Color =
        semantics.badgeContentColor?.let { resolveColorSpec(it, namedColors) } ?: fallback

    @Composable
    fun etchedDividerColors(
        fallbackDark: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = DefaultEtchedDarkAlpha),
        fallbackLight: Color = MaterialTheme.colorScheme.surfaceBright.copy(alpha = DefaultEtchedLightAlpha),
    ): Pair<Color, Color> {
        val darkSpec = semantics.etchedDividerDark
        val lightSpec = semantics.etchedDividerLight
        return if (darkSpec != null && lightSpec != null) {
            resolveColorSpec(darkSpec, namedColors) to resolveColorSpec(lightSpec, namedColors)
        } else {
            dividerColor(fallbackDark) to fallbackLight
        }
    }

    /** 槽位解析：外层已在毛玻璃气泡内时，嵌套槽位降级为轻量半透明 Solid，禁止二次 hazeBlur。 */
    @Composable
    fun surface(slot: SurfaceSlot, hazeState: HazeState?): SurfaceStyle {
        val base = resolveSurfaceStyle(
            spec = specFor(slot, hasGlassBackdrop = hazeState != null),
            namedColors = namedColors,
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
fun solidStyle(slot: SchemeColorSlot, alpha: Float = 1f): SurfaceStyle =
    resolveSurfaceStyle(SurfaceSpec(fill = FillSpec.Solid(ColorSpec.Scheme(slot), alpha)))

@Composable
fun solidColor(slot: SchemeColorSlot): Color = resolveColorSpec(ColorSpec.Scheme(slot))

private val DefaultEngine: SurfaceEngine by lazy {
    val defaultScheme = PresetThemes.first().getColorScheme(dark = false)
    val resolved = StyleResolver.resolve(
        pack = StylePackRegistry.Default,
        rawTuning = emptyMap(),
        baseScheme = defaultScheme,
        extendColors = lightExtendColors(),
        isDark = false,
        allowGlass = true,
    )
    SurfaceEngine(resolved)
}

val LocalInsideGlassSurface = staticCompositionLocalOf { false }

private const val NestedGlassTintAlpha = 0.48f
private const val PrimaryFillSelectionBgAlpha = 0.32f
private const val DefaultSelectionBgAlpha = 0.40f
private const val DefaultEtchedDarkAlpha = 0.55f
private const val DefaultEtchedLightAlpha = 0.45f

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
fun rememberSurfaceEngine(resolved: ResolvedStylePack): SurfaceEngine =
    remember(resolved) { SurfaceEngine(resolved) }

@Composable
fun rememberSurfaceEngine(
    pack: StylePack = LocalMioStyleKit.current,
    tuning: Map<String, StyleTuningValue> = emptyMap(),
    allowGlass: Boolean = true,
): SurfaceEngine {
    val scheme = MaterialTheme.colorScheme
    val extend = MaterialTheme.extendColors
    val isDark = LocalDarkMode.current
    val resolved = remember(pack, tuning, scheme, extend, isDark, allowGlass) {
        StyleResolver.resolve(
            pack = pack,
            rawTuning = tuning,
            baseScheme = scheme,
            extendColors = extend,
            isDark = isDark,
            allowGlass = allowGlass,
        )
    }
    return remember(resolved) { SurfaceEngine(resolved) }
}
