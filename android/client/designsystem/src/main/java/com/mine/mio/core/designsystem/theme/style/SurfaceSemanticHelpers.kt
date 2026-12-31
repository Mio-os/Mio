package com.mine.mio.core.designsystem.theme.style

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 合法底层语义表面构造助手（归口于 `theme/style/`）：
 * 供业务模块与 `designsystem/component/` 在页面画布、调色板色卡、媒体暗幕、纯描边透明态
 * 及图表/进度条底轨等场景替代裸 `SurfaceStyle(SurfaceFill.Solid(...))`。
 */

/** 页面 / 应用根画布纯底表面（零描边、零额外阴影）。 */
fun pageCanvasSurface(color: Color): SurfaceStyle =
    SurfaceStyle(fill = SurfaceFill.Solid(color))

/** 调色板 / 主题预览色卡表面（可选边框描边，零额外阴影）。 */
fun colorSwatchSurface(
    color: Color,
    borderColor: Color? = null,
    borderWidth: Dp = 0.dp,
): SurfaceStyle = SurfaceStyle(
    fill = SurfaceFill.Solid(color),
    stroke = if (borderColor != null && borderWidth > 0.dp) {
        SurfaceStroke(width = borderWidth, color = borderColor)
    } else {
        null
    },
)

/** 媒体灯箱 / 视频 / 图片预览暗幕表面（零描边、零额外阴影）。 */
fun mediaScrimSurface(color: Color): SurfaceStyle =
    SurfaceStyle(fill = SurfaceFill.Solid(color))

/** 纯描边透明表面（无填充、无阴影，仅在正线宽时绘制描边）。 */
fun outlinedTransparentSurface(
    borderColor: Color,
    borderWidth: Dp,
): SurfaceStyle = SurfaceStyle(
    fill = SurfaceFill.Solid(Color.Transparent),
    stroke = if (borderWidth > 0.dp) {
        SurfaceStroke(width = borderWidth, color = borderColor)
    } else {
        null
    },
)

/** 图表 / 进度条底轨表面（零描边、零额外阴影）。 */
fun dataTrackSurface(color: Color): SurfaceStyle =
    SurfaceStyle(fill = SurfaceFill.Solid(color))

/** 图表 / 昼夜进度条渐变激活轨表面（在锐角/无动效极简模式下自动退化为终色纯底）。 */
fun dataGradientTrackSurface(
    colors: List<Color>,
    solidFallback: Boolean = false,
    angleDeg: Float = 0f,
): SurfaceStyle = SurfaceStyle(
    fill = if (solidFallback || colors.size < 2) {
        SurfaceFill.Solid(colors.lastOrNull() ?: Color.Transparent)
    } else {
        SurfaceFill.Gradient(colors = colors, angleDeg = angleDeg)
    },
)

/** 预览/对比度计算用表面主底色提取（收口于 `theme/style/`，禁止业务层枚举 `SurfaceFill` 变体）。 */
fun SurfaceStyle.previewBackdropColor(fallback: Color): Color = when (val f = fill) {
    is SurfaceFill.Solid -> f.color
    is SurfaceFill.Grain -> f.color
    is SurfaceFill.Gradient -> f.colors.firstOrNull() ?: fallback
    is SurfaceFill.Glass -> f.tint.copy(alpha = f.tintAlpha)
    is SurfaceFill.Image -> fallback
}

/**
 * 交互持焦/选中描边叠加助手（收口于 `theme/style/`）：
 * 保留原 [SurfaceStyle] 的填充、圆角与阴影，仅将主描边与 `Uniform` 微描边提升至
 * `maxOf(stroke.width, fallbackHairline, minWidth)` 并着色为 [strokeColor]。
 */
fun SurfaceStyle.withFocusedStroke(
    strokeColor: Color,
    minWidth: Dp,
    fallbackHairline: Dp,
): SurfaceStyle {
    val resolvedWidth = maxOf(
        stroke?.width ?: 0.dp,
        fallbackHairline,
        minWidth,
    )
    return copy(
        stroke = SurfaceStroke(resolvedWidth, strokeColor),
        rimStroke = when (val rim = rimStroke) {
            is SurfaceRimStroke.Uniform -> SurfaceRimStroke.Uniform(maxOf(rim.width, resolvedWidth), strokeColor)
            else -> rim
        },
    )
}
