package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

// 表面渲染唯一收口：按 SurfaceStyle 装配「投影 + 填充 + 描边」，组件不得手拼三件套。
// Glass = clip 后 hazeBlur（hazeState == null 时降级平涂）；Route B（BackgroundOnly）仅采背景（无富背景时传 null 降级颗粒+发丝描边），
// Route A（LiveContent）由聊天页注入独立 chromeHazeState（背景 zIndex=0f + 消息列表 zIndex=1f）供悬浮顶栏/输入栏实时模糊。
// Grain = clip + 预烘焙瓷砖单次 SrcOver 平铺；Solid = background 自带形状
internal val GrainFillBlendMode: BlendMode = BlendMode.SrcOver

@Composable
fun Modifier.surface(
    style: SurfaceStyle,
    shape: Shape,
    hazeState: HazeState? = backdropHazeFor(LocalBackdrop.current),
    openTop: Boolean = false,
    openBottom: Boolean = false,
): Modifier {
    val fill: Modifier = when (val f = style.fill) {
        is SurfaceFill.Glass -> {
            val haze = hazeState
            if (haze != null) {
                Modifier
                    .clip(shape)
                    .hazeBlur(HazeInput.Sources(haze), f.hazeStyle)
            } else {
                Modifier.background(f.tint, shape)
            }
        }
        is SurfaceFill.Grain -> Modifier
            .clip(shape)
            .drawBehind { drawGrainFill(f) }
        is SurfaceFill.Gradient -> Modifier
            .clip(shape)
            .drawWithCache {
                val (start, end) = gradientEndpoints(size.width, size.height, f.angleDeg)
                val brush = if (f.stops != null) {
                    Brush.linearGradient(
                        colorStops = f.stops.zip(f.colors).toTypedArray(),
                        start = start,
                        end = end,
                    )
                } else {
                    Brush.linearGradient(colors = f.colors, start = start, end = end)
                }
                onDrawBehind { drawRect(brush) }
            }
        is SurfaceFill.Image -> Modifier
            .clip(shape)
            .drawBehind {
                if (!f.ready) {
                    // 未就绪主题 scrim 占位（alpha 0.5，经 SurfaceEngine 从激活 StylePack.colorScheme.scrim 解析）
                    drawRect(f.placeholderScrimColor.copy(alpha = 0.5f))
                } else {
                    drawImageCover(f)
                    if (f.overlayAlpha > 0f) {
                        drawRect(f.overlayColor.copy(alpha = f.overlayAlpha))
                    }
                }
            }
        is SurfaceFill.Solid -> Modifier.background(f.color, shape)
    }
    val composed = this
        .applyOuterShadows(style, shape, openTop, openBottom)
        .then(fill)
        .applyInnerShadows(style, shape, openTop, openBottom)
        .applyRimStroke(style, shape, openTop, openBottom)
    val customMod = style.customModifier
    return if (customMod != null) composed.customMod(shape) else composed
}

/** 外阴影独立挂点：供内层需开启 `CompositingStrategy.Offscreen` 挖孔的气泡将外阴影前置到离屏 FBO 之外，防止外影被硬裁切。 */
fun Modifier.surfaceOuterShadows(
    style: SurfaceStyle,
    shape: Shape,
): Modifier = applyOuterShadows(style, shape)

fun SurfaceStyle.withoutOuterShadows(): SurfaceStyle =
    if (outerShadows.isEmpty() && elevation == 0.dp) this else copy(elevation = 0.dp, outerShadows = emptyList())

private val SeamShadowClipExtend = 64.dp
private val SeamInnerShadowExtend = 32.dp
private val ZeroBlurRadiusDp = 0.dp

/**
 * 风格包感知的模糊修饰符：仅当 [LocalSurfaceEngine.current.allowsBlur] 为 true 且 [radius] > 0.dp 时
 * 应用原生 `Modifier.blur`；在不支持模糊的风格包或禁用毛玻璃时严格空操作。
 */
@Composable
fun Modifier.styleBlur(
    radius: Dp,
    edgeTreatment: BlurredEdgeTreatment = BlurredEdgeTreatment.Rectangle,
): Modifier {
    if (radius <= ZeroBlurRadiusDp || !LocalSurfaceEngine.current.allowsBlur) return this
    return this.blur(radius, edgeTreatment)
}

/** 通道 1：外阴影原语（非胶囊圆角/矩形且模糊半径 ≥ 2dp 走尺寸无关 9-patch 预烘焙纹理；异形/胶囊/亚 2dp 微光回落 Compose `dropShadow`）。 */
internal fun Modifier.applyOuterShadows(
    style: SurfaceStyle,
    shape: Shape,
    openTop: Boolean = false,
    openBottom: Boolean = false,
): Modifier {
    val hasShadow = style.outerShadows.isNotEmpty() || style.elevation > 0.dp
    if (!hasShadow) return this
    if (style.outerShadows.supportsNinePatchShadow() && shape.supportsNinePatchShadow()) {
        return this.ninePatchOuterShadows(
            layers = style.outerShadows,
            shape = shape,
            openTop = openTop,
            openBottom = openBottom,
            seamClipExtend = SeamShadowClipExtend,
        )
    }
    val base = if (openTop || openBottom) {
        this.drawWithContent {
            val pad = SeamShadowClipExtend.toPx()
            clipRect(
                left = -pad,
                top = if (openTop) 0f else -pad,
                right = size.width + pad,
                bottom = if (openBottom) size.height else size.height + pad,
            ) {
                this@drawWithContent.drawContent()
            }
        }
    } else {
        this
    }
    if (style.outerShadows.isNotEmpty()) {
        var mod = base
        for (layer in style.outerShadows) {
            mod = mod.dropShadow(
                shape = shape,
                shadow = Shadow(
                    radius = layer.radius,
                    color = layer.color,
                    spread = layer.spread,
                    offset = DpOffset(layer.offsetX, layer.offsetY),
                ),
            )
        }
        return mod
    }
    return base.shadow(style.elevation, shape)
}

/** 通道 3：内阴影原语（非胶囊圆角/矩形且模糊半径 ≥ 2dp 走尺寸无关 9-patch 反转模糊纹理；异形/胶囊/亚 2dp 微光回落 Compose `innerShadow`）。 */
internal fun Modifier.applyInnerShadows(
    style: SurfaceStyle,
    shape: Shape,
    openTop: Boolean = false,
    openBottom: Boolean = false,
): Modifier {
    if (style.innerShadows.isEmpty()) return this
    if (style.innerShadows.supportsNinePatchShadow() && shape.supportsNinePatchShadow()) {
        return this.ninePatchInnerShadows(
            layers = style.innerShadows,
            shape = shape,
            openTop = openTop,
            openBottom = openBottom,
            seamInnerExtend = SeamInnerShadowExtend,
        )
    }
    val shadowShape = if (openTop || openBottom) {
        OpenEdgeExtendedShape(shape, openTop, openBottom)
    } else {
        shape
    }
    var mod = this
    for (layer in style.innerShadows) {
        mod = mod.innerShadow(
            shape = shadowShape,
            shadow = Shadow(
                radius = layer.radius,
                color = layer.color,
                spread = layer.spread,
                offset = DpOffset(layer.offsetX, layer.offsetY),
            ),
        )
    }
    return mod
}

private class OpenEdgeExtendedShape(
    private val delegate: Shape,
    private val openTop: Boolean,
    private val openBottom: Boolean,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val extend = with(density) { SeamInnerShadowExtend.toPx() }
        val above = if (openTop) extend else 0f
        val below = if (openBottom) extend else 0f
        val extendedSize = Size(size.width, size.height + above + below)
        return when (val raw = delegate.createOutline(extendedSize, layoutDirection, density)) {
            is Outline.Rectangle -> Outline.Rectangle(
                Rect(raw.rect.left, raw.rect.top - above, raw.rect.right, raw.rect.bottom - above),
            )
            is Outline.Rounded -> {
                val r = raw.roundRect
                Outline.Rounded(
                    RoundRect(
                        left = r.left,
                        top = r.top - above,
                        right = r.right,
                        bottom = r.bottom - above,
                        topLeftCornerRadius = r.topLeftCornerRadius,
                        topRightCornerRadius = r.topRightCornerRadius,
                        bottomRightCornerRadius = r.bottomRightCornerRadius,
                        bottomLeftCornerRadius = r.bottomLeftCornerRadius,
                    ),
                )
            }
            is Outline.Generic -> {
                val shifted = Path().apply {
                    addPath(raw.path, Offset(0f, -above))
                }
                Outline.Generic(shifted)
            }
        }
    }
}

/** 通道 4：方向性微描边原语（优先消费 `rimStroke` 支持 135° 斜面高光边，无则回退传统 `stroke`）。 */
internal fun Modifier.applyRimStroke(
    style: SurfaceStyle,
    shape: Shape,
    openTop: Boolean = false,
    openBottom: Boolean = false,
): Modifier {
    when (val rim = style.rimStroke) {
        is SurfaceRimStroke.Uniform -> {
            val legacy = SurfaceStroke(rim.width, rim.color)
            return if (openTop || openBottom) {
                this.segmentStroke(legacy, shape, openTop, openBottom)
            } else {
                this.border(rim.width, rim.color, shape)
            }
        }
        is SurfaceRimStroke.DirectionalBevel -> {
            return this.directionalBevelStroke(rim, shape, openTop, openBottom)
        }
        null -> {
            val stroke = style.stroke ?: return this
            return if (openTop || openBottom) {
                this.segmentStroke(stroke, shape, openTop, openBottom)
            } else {
                this.border(stroke.width, stroke.color, shape)
            }
        }
    }
}

private fun Modifier.directionalBevelStroke(
    bevel: SurfaceRimStroke.DirectionalBevel,
    shape: Shape,
    openTop: Boolean,
    openBottom: Boolean,
): Modifier = drawWithCache {
    val width = bevel.width.toPx().coerceAtLeast(1f)
    val inset = width / 2f
    val above = if (openTop) width else 0f
    val below = if (openBottom) width else 0f
    val outlineW = (size.width - width).coerceAtLeast(0f)
    val outlineH = (size.height - width + above + below).coerceAtLeast(0f)
    if (outlineW <= 0.5f || outlineH <= 0.5f) {
        return@drawWithCache onDrawWithContent { drawContent() }
    }
    val outlineSize = Size(outlineW, outlineH)
    val outline = shape.createOutline(outlineSize, layoutDirection, this)
    val (start, end) = gradientEndpoints(outlineSize.width, outlineSize.height, bevel.angleDeg)
    val brush = Brush.linearGradient(
        colorStops = arrayOf(
            0f to bevel.lightColor,
            0.5f to Color.Transparent,
            1f to bevel.darkColor,
        ),
        start = start,
        end = end,
    )
    val line = Stroke(width)
    onDrawWithContent {
        drawContent()
        clipRect {
            translate(inset, inset - above) {
                drawOutline(outline, brush, style = line)
            }
        }
    }
}

internal fun DrawScope.drawGrainFill(fill: SurfaceFill.Grain) {
    drawRect(brush = fill.brush, blendMode = GrainFillBlendMode)
}

// The outline extends past open edges, leaving only the sides and any exterior rounded end.
internal fun Modifier.segmentStroke(
    stroke: SurfaceStroke,
    shape: Shape,
    openTop: Boolean,
    openBottom: Boolean,
): Modifier = drawWithCache {
    val width = stroke.width.toPx().coerceAtLeast(1f)
    val inset = width / 2f
    val above = if (openTop) width else 0f
    val below = if (openBottom) width else 0f
    val outlineW = (size.width - width).coerceAtLeast(0f)
    val outlineH = (size.height - width + above + below).coerceAtLeast(0f)
    if (outlineW <= 0.5f || outlineH <= 0.5f) {
        return@drawWithCache onDrawWithContent { drawContent() }
    }
    val outlineSize = Size(outlineW, outlineH)
    val outline = shape.createOutline(outlineSize, layoutDirection, this)
    val line = Stroke(width)
    onDrawWithContent {
        drawContent()
        clipRect {
            translate(inset, inset - above) { drawOutline(outline, stroke.color, style = line) }
        }
    }
}

// 渐变端点（CSS 语义角度：0° = 左→右、90° = 上→下）：以节点中心对称张成
internal fun gradientEndpoints(width: Float, height: Float, angleDeg: Float): Pair<Offset, Offset> {
    val rad = Math.toRadians(angleDeg.toDouble())
    val dx = cos(rad).toFloat()
    val dy = sin(rad).toFloat()
    val cx = width / 2f
    val cy = height / 2f
    return Offset(cx - cx * dx, cy - cy * dy) to Offset(cx + cx * dx, cy + cy * dy)
}

// 铺图：Crop = 等比覆盖居中裁切（其它 fit 暂按覆盖处理，P5 消费面出现再扩）
private fun DrawScope.drawImageCover(f: SurfaceFill.Image) {
    val intrinsic = f.painter.intrinsicSize
    if (intrinsic == Size.Unspecified || intrinsic.width == 0f || intrinsic.height == 0f) return
    val (offset, dst) = coverPlacement(size, intrinsic)
    withTransform({ translate(offset.x, offset.y) }) {
        with(f.painter) { draw(size = dst, alpha = 1f) }
    }
}

// 覆盖铺法的等比矩形（纯函数）：scale = max(dst/src)，居中
internal fun coverPlacement(dst: Size, src: Size): Pair<Offset, Size> {
    val scale = max(dst.width / src.width, dst.height / src.height)
    val w = src.width * scale
    val h = src.height * scale
    return Offset((dst.width - w) / 2f, (dst.height - h) / 2f) to Size(w, h)
}
