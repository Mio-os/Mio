package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import kotlin.math.cos
import kotlin.math.sin

// 表面渲染唯一收口：按 SurfaceStyle 装配「投影 + 填充 + 描边」，组件不得手拼三件套。
// Glass = clip 后 hazeBlur（无采样源降级平涂）；Grain = clip + 同层两笔；Solid = background 自带形状
fun Modifier.surface(style: SurfaceStyle, shape: Shape, hazeState: HazeState? = null): Modifier {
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
            .drawBehind {
                val (start, end) = gradientEndpoints(size.width, size.height, f.angleDeg)
                drawRect(
                    brush = if (f.stops != null) {
                        Brush.linearGradient(
                            colorStops = f.stops.zip(f.colors).toTypedArray(),
                            start = start,
                            end = end,
                        )
                    } else {
                        Brush.linearGradient(colors = f.colors, start = start, end = end)
                    },
                )
            }
        is SurfaceFill.Solid -> Modifier.background(f.color, shape)
    }
    val elevation = if (style.elevation > 0.dp) Modifier.shadow(style.elevation, shape) else Modifier
    val stroke = style.stroke?.let { Modifier.border(it.width, it.color, shape) } ?: Modifier
    return this.then(elevation).then(fill).then(stroke)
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
