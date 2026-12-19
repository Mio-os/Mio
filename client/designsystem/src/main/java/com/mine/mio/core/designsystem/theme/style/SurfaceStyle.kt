package com.mine.mio.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.blur.HazeBlurStyle

// 表面填充策略：一个槽位的表面「涂什么」，纯数据声明；组件只消费槽位，风格包整族换配方
sealed interface SurfaceFill {

    // 纯色平涂：气泡关闭态的「完全透明」与无贴图场景兜底
    @Immutable
    data class Solid(val color: Color) : SurfaceFill

    // 平色 + 预烘焙柔光噪点颗粒：128×128 瓷砖在后台按底色烘焙（未命中时首帧先画同色 SolidColor，零主线程阻塞），
    // 绘制期仅单次 SrcOver 平铺（零 GPU 帧缓冲回读）
    @Immutable
    data class Grain(
        val color: Color,
        val brush: Brush,
        val grainAlpha: Float,
    ) : SurfaceFill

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

// 「气泡关闭」变体：纯色 / 质感 / 玻璃三档统一完全隐身（无填充、无模糊、无描边、无投影）
fun SurfaceStyle.untinted(): SurfaceStyle =
    copy(fill = SurfaceFill.Solid(Color.Transparent), stroke = null, elevation = 0.dp)
