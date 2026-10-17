package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.glassHazeStyle
import dev.chrisbanes.haze.blur.HazeBlurStyle

/**
 * 表面填充策略：一个槽位的表面「涂什么」，纯数据声明。
 * 抽象层语义 = 组件只消费 [SurfaceStyle] 槽位，不认识具体风格；风格包（[SurfaceStylePack]）整族换配方，
 * 所有消费点全局生效（对标 MaterialTheme.colorScheme 的槽位机制）。
 */
sealed interface SurfaceFill {

    /** 纯色平涂：气泡关闭态的「完全透明」与无贴图场景兜底。 */
    @Immutable
    data class Solid(val color: Color) : SurfaceFill

    /**
     * 平色 + softlight 噪点颗粒：复刻毛玻璃在纯色背景下的观感——
     * 颜色混合（tint 与背景按比例调和）+ 磨砂颗粒（静态贴图采样，无 GPU 模糊、无采样层）。
     * 颗粒画在同层底色之上（drawBehind 两笔，不开 saveLayer）。
     */
    @Immutable
    data class Grain(val color: Color, val brush: ShaderBrush, val grainAlpha: Float) : SurfaceFill

    /**
     * 毛玻璃：tint + 模糊半径 + **组合期解析好的** [HazeBlurStyle]（配方 = theme/glassHazeStyle；
     * 解析读 MaterialTheme，只能在组合期做，渲染收口零组合期调用）。tint/radius 保留给 [untinted] 变体重解析。
     */
    @Immutable
    data class Glass(
        val tint: Color,
        val blurRadius: Dp,
        val hazeStyle: HazeBlurStyle,
    ) : SurfaceFill
}

/** 发丝描边规格：宽 + 色。 */
@Immutable
data class SurfaceStroke(val width: Dp, val color: Color)

/**
 * 单个表面槽位的完整外观说明书：填充 + 描边 + 投影。
 * 渲染唯一收口 = [Modifier.surface]（同包 SurfaceModifier.kt）；组件不得手拼 clip/hazeBlur/border 三件套。
 */
@Immutable
data class SurfaceStyle(
    val fill: SurfaceFill,
    val stroke: SurfaceStroke? = null,
    val elevation: Dp = 0.dp,
)

/**
 * 「气泡关闭」变体：tint 置透明——玻璃态 = 无色玻璃（仍糊 + 描边，配方需在组合期重解析故本函数 @Composable）；
 * 平涂/颗粒态 = 完全隐身（无填充、无描边、无投影）。编码既有语义：气泡关 + 玻璃关 = 不渲染任何表面。
 */
@Composable
fun SurfaceStyle.untinted(): SurfaceStyle = when (val f = fill) {
    is SurfaceFill.Glass -> copy(fill = f.copy(tint = Color.Transparent, hazeStyle = glassHazeStyle(Color.Transparent, f.blurRadius)))
    else -> copy(fill = SurfaceFill.Solid(Color.Transparent), stroke = null, elevation = 0.dp)
}
