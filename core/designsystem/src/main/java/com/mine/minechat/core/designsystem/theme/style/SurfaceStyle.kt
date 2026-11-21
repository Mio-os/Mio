package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.glassHazeStyle
import dev.chrisbanes.haze.blur.HazeBlurStyle

// 表面填充策略：一个槽位的表面「涂什么」，纯数据声明；组件只消费槽位，风格包整族换配方
sealed interface SurfaceFill {

    // 纯色平涂：气泡关闭态的「完全透明」与无贴图场景兜底
    @Immutable
    data class Solid(val color: Color) : SurfaceFill

    // 平色 + softlight 噪点颗粒：复刻毛玻璃在纯色背景下的观感（静态贴图采样，无 GPU 模糊）
    @Immutable
    data class Grain(val color: Color, val brush: ShaderBrush, val grainAlpha: Float) : SurfaceFill

    // 渐变平涂：色站 + 角度（CSS 语义：0° = 左→右、90° = 上→下），端点绘制期按节点尺寸求
    @Immutable
    data class Gradient(
        val colors: List<Color>,
        val stops: List<Float>? = null,
        val angleDeg: Float = 0f,
    ) : SurfaceFill

    // 图片贴图：Coil 异步 painter + 就绪态；未就绪绘制保守 scrim（黑 0.5），就绪后按 fit 铺图 + 可读性遮罩
    @Immutable
    data class Image(
        val painter: Painter,
        val fit: ContentScale,
        val overlayColor: Color,
        val overlayAlpha: Float,
        val ready: Boolean,
    ) : SurfaceFill

    // 毛玻璃：tint + 模糊半径 + 组合期解析好的 HazeBlurStyle（渲染收口零组合期调用）
    @Immutable
    data class Glass(
        val tint: Color,
        val blurRadius: Dp,
        val hazeStyle: HazeBlurStyle,
    ) : SurfaceFill
}

// 发丝描边规格：宽 + 色
@Immutable
data class SurfaceStroke(val width: Dp, val color: Color)

// 单个表面槽位的完整外观说明书：填充 + 描边 + 投影；
// 渲染唯一收口 = Modifier.surface，组件不得手拼 clip/hazeBlur/border 三件套
@Immutable
data class SurfaceStyle(
    val fill: SurfaceFill,
    val stroke: SurfaceStroke? = null,
    val elevation: Dp = 0.dp,
)

// 「气泡关闭」变体：玻璃态 = 无色玻璃，平涂/颗粒态 = 完全隐身（无填充、无描边、无投影）
@Composable
fun SurfaceStyle.untinted(): SurfaceStyle = when (val f = fill) {
    is SurfaceFill.Glass -> copy(fill = f.copy(tint = Color.Transparent, hazeStyle = glassHazeStyle(Color.Transparent, f.blurRadius)))
    else -> copy(fill = SurfaceFill.Solid(Color.Transparent), stroke = null, elevation = 0.dp)
}
