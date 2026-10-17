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

/**
 * 表面渲染唯一收口：按 [SurfaceStyle] 说明书装配「投影 + 填充 + 描边」。
 * 组件只交三样：槽位风格、几何形状、（玻璃态）采样源——不得再手拼 clip/hazeBlur/border 三件套。
 * 全程零组合期调用（Glass 的 HazeBlurStyle 已由风格包在组合期解析好）。
 *
 * - [SurfaceFill.Glass]：先 clip 再 hazeBlur（hazeBlur 画矩形不认 shape）；无采样源时降级 tint 平涂。
 * - [SurfaceFill.Grain]：clip + 同层两笔（底色 + softlight 颗粒），不开 saveLayer——颗粒必须与底色同层才混得上。
 * - [SurfaceFill.Solid]：background(color, shape) 自带形状，无需 clip。
 * - 投影在最外层（画在填充之下）；配 Surface 壳时其 color 传 Transparent，填充一律由本收口负责。
 */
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
