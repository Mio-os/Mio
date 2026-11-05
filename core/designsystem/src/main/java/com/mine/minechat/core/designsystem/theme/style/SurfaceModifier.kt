package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur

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
        is SurfaceFill.Solid -> Modifier.background(f.color, shape)
    }
    val elevation = if (style.elevation > 0.dp) Modifier.shadow(style.elevation, shape) else Modifier
    val stroke = style.stroke?.let { Modifier.border(it.width, it.color, shape) } ?: Modifier
    return this.then(elevation).then(fill).then(stroke)
}
