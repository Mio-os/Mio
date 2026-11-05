package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

// 空心环外径：描边外缘直径，环外半径 = 一半，同时是轨道两端留白与档位落点的唯一基准
internal val HollowThumbSize = 18.dp
private val HollowThumbBorderWidth = 3.dp
private val HollowThumbCoreSize = 9.dp
// 轨道条高：与 M3 Expressive 轨道同高（16dp），两端全圆角 = 高的一半
private val HollowTrackHeight = 16.dp
// 档位圆点直径（仅离散档位滑条）：显眼于轨道又不顶到环内孔
private val HollowLevelDotSize = 6.dp

// 自绘轨道层（全项目滑条唯一轨道实现，连续/离散共用）：轨道条 + 环脚印圆缺口 + 可选档位圆点 + 空心环。
// 缺口 = 环外圆本身（与轨道条做 Difference），环心行程 = 槽整宽；levelCount ≥ 2 时画档位圆点，连续滑条传 0
@Composable
internal fun HollowSliderTrack(
    state: SliderState,
    levelCount: Int = 0,
) {
    val density = LocalDensity.current
    val radius = with(density) { HollowThumbSize.toPx() } / 2f
    val dotRadius = with(density) { HollowLevelDotSize.toPx() } / 2f
    val trackHeight = with(density) { HollowTrackHeight.toPx() }
    val colors = SliderDefaults.colors()
    val ringColor = MaterialTheme.colorScheme.primary
    Canvas(modifier = Modifier.fillMaxWidth().height(HollowTrackHeight)) {
        val length = size.width
        if (length <= 0f) return@Canvas
        val barRadius = trackHeight / 2f
        // 归一化位置：SliderState 暴露 trackRange，无需调用方重复传值域
        val range = state.trackRange
        val span = range.endInclusive - range.start
        val fraction = if (span <= 0f) 0f else ((state.value - range.start) / span).coerceIn(0f, 1f)
        val ringX = fraction * length
        val cut = hollowRingCutPath(ringX = ringX, centerY = center.y, radius = radius)
        // 底轨（未活动色）：环心 → 槽右端再外扩一个 r；外端全圆，缺口侧由环外圆咬掉
        drawPath(
            path = hollowBarPath(
                startX = ringX,
                endX = length + radius,
                height = trackHeight,
                leftRadius = 0f,
                rightRadius = barRadius,
                cut = cut,
            ),
            color = colors.inactiveTrackColor,
        )
        // 活动色：槽左端外扩一个 r → 环心；外端全圆，缺口侧由环外圆咬掉
        drawPath(
            path = hollowBarPath(
                startX = -radius,
                endX = ringX,
                height = trackHeight,
                leftRadius = barRadius,
                rightRadius = 0f,
                cut = cut,
            ),
            color = colors.activeTrackColor,
        )
        drawLevelDots(
            levelCount = levelCount,
            length = length,
            ringX = ringX,
            dotRadius = dotRadius,
            centerY = center.y,
            colors = colors,
        )
        drawHollowRing(center = Offset(ringX, center.y), color = ringColor)
    }
}

// 空心环 DrawScope 版：18dp 外径描边环 + 中心 9dp 实心点，连续/离散滑条共用
internal fun DrawScope.drawHollowRing(center: Offset, color: Color) {
    val border = HollowThumbBorderWidth.toPx()
    drawCircle(
        color = color,
        radius = HollowThumbSize.toPx() / 2f - border / 2f,
        center = center,
        style = Stroke(width = border),
    )
    drawCircle(color = color, radius = HollowThumbCoreSize.toPx() / 2f, center = center)
}

// 档位圆点/标签落点（滑条局部 px）：槽起点 = 一个环外径 + 槽整宽等分，与环心口径同源
internal fun hollowTrackCenterX(fraction: Float, sliderWidth: Float, radius: Float): Float =
    2f * radius + fraction * (sliderWidth - 4f * radius)

// 档位圆点层（离散档位滑条专有）：全档等距等大，选中那颗落在环内
private fun DrawScope.drawLevelDots(
    levelCount: Int,
    length: Float,
    ringX: Float,
    dotRadius: Float,
    centerY: Float,
    colors: SliderColors,
) {
    if (levelCount < 2) return
    val step = (levelCount - 1).toFloat()
    for (index in 0 until levelCount) {
        val dotX = index / step * length
        drawCircle(
            color = if (dotX <= ringX) colors.activeTickColor else colors.inactiveTickColor,
            radius = dotRadius,
            center = Offset(dotX, centerY),
        )
    }
}

// 环外圆挖孔路径（缺口 = 环脚印本身）；半径必须与 drawHollowRing 的环外缘同值，否则相切处漏 1px 缝
private fun hollowRingCutPath(ringX: Float, centerY: Float, radius: Float): Path = Path().apply {
    addOval(Rect(ringX - radius, centerY - radius, ringX + radius, centerY + radius))
}

// 轨道条路径：[startX, endX] 区间，左右端各自圆角（0 = 平口），再减去环外圆
private fun hollowBarPath(
    startX: Float,
    endX: Float,
    height: Float,
    leftRadius: Float,
    rightRadius: Float,
    cut: Path,
): Path = Path().apply {
    op(
        Path().apply {
            addRoundRect(
                RoundRect(
                    rect = Rect(startX, 0f, endX, height),
                    topLeft = CornerRadius(leftRadius),
                    bottomLeft = CornerRadius(leftRadius),
                    topRight = CornerRadius(rightRadius),
                    bottomRight = CornerRadius(rightRadius),
                )
            )
        },
        cut,
        PathOperation.Difference,
    )
}