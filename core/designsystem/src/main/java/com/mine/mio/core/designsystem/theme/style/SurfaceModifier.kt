package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

// 表面渲染唯一收口：按 SurfaceStyle 装配「投影 + 填充 + 描边」，组件不得手拼三件套。
// Glass = clip 后 hazeBlur（无采样源降级平涂）；Grain = clip + 同层两笔；Solid = background 自带形状
fun Modifier.surface(
    style: SurfaceStyle,
    shape: Shape,
    hazeState: HazeState? = null,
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
            .drawBehind {
                drawRect(f.color)
                drawRect(brush = f.brush, alpha = f.grainAlpha, blendMode = BlendMode.Softlight)
            }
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
                    // 未就绪保守 scrim（黑 0.5，§3.4）——不允许「先白字后变黑字」的跳变
                    drawRect(Color.Black.copy(alpha = 0.5f))
                } else {
                    drawImageCover(f)
                    if (f.overlayAlpha > 0f) {
                        drawRect(f.overlayColor.copy(alpha = f.overlayAlpha))
                    }
                }
            }
        is SurfaceFill.Solid -> Modifier.background(f.color, shape)
    }
    val elevation = if (style.elevation > 0.dp) Modifier.shadow(style.elevation, shape) else Modifier
    val stroke = style.stroke?.let {
        if (openTop || openBottom) Modifier.segmentStroke(it, shape, openTop, openBottom)
        else Modifier.border(it.width, it.color, shape)
    } ?: Modifier
    return this.then(elevation).then(fill).then(stroke)
}

// The outline extends past open edges, leaving only the sides and any exterior rounded end.
private fun Modifier.segmentStroke(
    stroke: SurfaceStroke,
    shape: Shape,
    openTop: Boolean,
    openBottom: Boolean,
): Modifier = drawWithCache {
    val width = stroke.width.toPx().coerceAtLeast(1f)
    val inset = width / 2f
    val above = if (openTop) width else 0f
    val below = if (openBottom) width else 0f
    val outlineSize = Size((size.width - width).coerceAtLeast(0f), (size.height - width + above + below).coerceAtLeast(0f))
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

// 绘制阶段直接渲染单个连续气泡段（Solid/Grain/Gradient/Image + 描边）；Glass 需 Haze 节点，不走此路径。
fun DrawScope.drawSurfaceRect(
    style: SurfaceStyle,
    shape: Shape,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    openTop: Boolean = false,
    openBottom: Boolean = false,
) {
    if (width <= 0f || height <= 0f) return
    val rectSize = Size(width, height)
    val outline = shape.createOutline(rectSize, layoutDirection, this)
    val clipPath = Path().apply {
        when (outline) {
            is Outline.Rectangle -> addRect(outline.rect)
            is Outline.Rounded -> addRoundRect(outline.roundRect)
            is Outline.Generic -> addPath(outline.path)
        }
    }
    translate(left, top) {
        when (val f = style.fill) {
            is SurfaceFill.Solid -> if (f.color.alpha > 0f) drawOutline(outline, f.color)
            is SurfaceFill.Glass -> if (f.tint.alpha > 0f) drawOutline(outline, f.tint)
            is SurfaceFill.Grain -> clipPath(clipPath) {
                drawRect(f.color, size = rectSize)
                drawRect(brush = f.brush, alpha = f.grainAlpha, blendMode = BlendMode.Softlight, size = rectSize)
            }
            is SurfaceFill.Gradient -> clipPath(clipPath) {
                val (start, end) = gradientEndpoints(width, height, f.angleDeg)
                val brush = if (f.stops != null) {
                    Brush.linearGradient(colorStops = f.stops.zip(f.colors).toTypedArray(), start = start, end = end)
                } else {
                    Brush.linearGradient(colors = f.colors, start = start, end = end)
                }
                drawRect(brush = brush, size = rectSize)
            }
            is SurfaceFill.Image -> clipPath(clipPath) {
                if (!f.ready) {
                    drawRect(Color.Black.copy(alpha = 0.5f), size = rectSize)
                } else {
                    val intrinsic = f.painter.intrinsicSize
                    if (intrinsic != Size.Unspecified && intrinsic.width > 0f && intrinsic.height > 0f) {
                        val (offset, dst) = coverPlacement(rectSize, intrinsic)
                        withTransform({ translate(offset.x, offset.y) }) {
                            with(f.painter) { draw(size = dst, alpha = 1f) }
                        }
                    }
                    if (f.overlayAlpha > 0f) drawRect(f.overlayColor.copy(alpha = f.overlayAlpha), size = rectSize)
                }
            }
        }
        style.stroke?.let { stroke -> drawSurfaceStroke(stroke, shape, width, height, openTop, openBottom) }
    }
}

fun DrawScope.drawSurfaceStroke(
    stroke: SurfaceStroke,
    shape: Shape,
    width: Float,
    height: Float,
    openTop: Boolean,
    openBottom: Boolean,
) {
    val strokePx = stroke.width.toPx().coerceAtLeast(1f)
    val inset = strokePx / 2f
    val above = if (openTop) strokePx else 0f
    val below = if (openBottom) strokePx else 0f
    val outlineSize = Size((width - strokePx).coerceAtLeast(0f), (height - strokePx + above + below).coerceAtLeast(0f))
    val outline = shape.createOutline(outlineSize, layoutDirection, this)
    clipRect(left = 0f, top = 0f, right = width, bottom = height) {
        translate(inset, inset - above) { drawOutline(outline, stroke.color, style = Stroke(strokePx)) }
    }
}
