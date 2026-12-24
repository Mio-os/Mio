package com.mine.mio.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.GlassTintAlpha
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

    // 毛玻璃：tint + tintAlpha + 模糊半径 + 组合期解析好的 HazeBlurStyle（静态预模糊与实时模糊统一消费配方不透明度）
    @Immutable
    data class Glass(
        val tint: Color,
        val blurRadius: Dp,
        val hazeStyle: HazeBlurStyle,
        val tintAlpha: Float = GlassTintAlpha,
    ) : SurfaceFill
}

// 发丝描边规格：宽 + 色
@Immutable
data class SurfaceStroke(val width: Dp, val color: Color)

// 渲染态阴影层（通道 1 外阴影 / 通道 3 内阴影）
@Immutable
data class SurfaceShadowLayer(
    val radius: Dp,
    val spread: Dp = 0.dp,
    val offsetX: Dp = 0.dp,
    val offsetY: Dp = 0.dp,
    val color: Color,
)

// 渲染态方向性微描边（通道 4）
sealed interface SurfaceRimStroke {
    @Immutable
    data class Uniform(val width: Dp, val color: Color) : SurfaceRimStroke

    @Immutable
    data class DirectionalBevel(
        val width: Dp,
        val lightColor: Color,
        val darkColor: Color,
        val angleDeg: Float = 135f,
    ) : SurfaceRimStroke
}

// 单个表面槽位的完整外观说明书：4 通道（外影 + 填充 + 内影 + 方向微边）；
// 渲染唯一收口 = Modifier.surface（及 ViewportClampedGlassSurface 复用同一组原语），组件不得手拼三件套
@Immutable
data class SurfaceStyle(
    val fill: SurfaceFill,
    val stroke: SurfaceStroke? = null,
    val elevation: Dp = 0.dp,
    val outerShadows: List<SurfaceShadowLayer> = emptyList(),
    val innerShadows: List<SurfaceShadowLayer> = emptyList(),
    val rimStroke: SurfaceRimStroke? = null,
)

// 「气泡关闭」变体：全部材质统一完全隐身（无填充、无模糊、无描边、无内外阴影）
fun SurfaceStyle.untinted(): SurfaceStyle = copy(
    fill = SurfaceFill.Solid(Color.Transparent),
    stroke = null,
    elevation = 0.dp,
    outerShadows = emptyList(),
    innerShadows = emptyList(),
    rimStroke = null,
)

/**
 * 声明式表面光学渲染特征（纯函数由 [SurfaceStyle] 4 个通道自动推导，零风格名或基底枚举硬编码）：
 * 未来内置新增或用户导入的任意自定义材质包均通过此特征自动决定图层缓存与隔离策略。
 */
@Immutable
data class SurfaceOpticalProfile(
    /** 表面绘制是否与窗口滚动坐标无关（非实时折射采样）。 */
    val isPositionInvariant: Boolean,
    /** 半径 > 0 的内外模糊软阴影总层数。 */
    val blurShadowLayerCount: Int,
    /** 外壳含多层阴影、内凹阴影或方向性斜面描边，需将前景正文隔离至独立 `RenderNode` 防止滚屏裁剪互相重录。 */
    val benefitsFromIsolatedContentLayer: Boolean,
)

fun SurfaceStyle.opticalProfile(): SurfaceOpticalProfile {
    val invariant = fill !is SurfaceFill.Glass
    val blurShadows = outerShadows.count { it.radius > 0.dp } + innerShadows.count { it.radius > 0.dp }
    val hasComplexOptics = blurShadows > 0 ||
        elevation > 0.dp ||
        rimStroke is SurfaceRimStroke.DirectionalBevel ||
        fill is SurfaceFill.Grain ||
        fill is SurfaceFill.Gradient
    return SurfaceOpticalProfile(
        isPositionInvariant = invariant,
        blurShadowLayerCount = blurShadows,
        benefitsFromIsolatedContentLayer = invariant && hasComplexOptics,
    )
}
