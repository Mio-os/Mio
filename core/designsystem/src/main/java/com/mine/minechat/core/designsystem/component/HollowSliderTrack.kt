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

// 空心环尺寸（集中声明，design/claude/ui-rules.md §3.7）：连续滑条与离散档位滑条共用同一套口径
/** 空心环外径：描边外缘直径，环外半径 = 一半，同时是轨道两端留白与档位落点的唯一基准 */
internal val HollowThumbSize = 18.dp
private val HollowThumbBorderWidth = 3.dp
private val HollowThumbCoreSize = 9.dp
/** 轨道条高：与 M3 Expressive 轨道同高（SliderTokens 的 TrackHeight = 16dp），两端全圆角 = 高的一半 */
private val HollowTrackHeight = 16.dp
/** 档位圆点直径（仅离散档位滑条）：显眼于轨道，又不顶到空心环内孔（18dp − 2×3dp = 12dp） */
private val HollowLevelDotSize = 6.dp

/**
 * 自绘轨道层（全项目滑条唯一轨道实现，连续滑条与离散档位滑条共用）：
 * 轨道条 + 环脚印圆缺口 + 可选档位圆点 + 空心环，一笔画完。
 *
 * 几何口径（唯一真相，r = 环外半径 = [HollowThumbSize]/2）：
 *  - 轨道槽 = 滑条宽 − 2×环外径（由 2×环宽的隐形滑块占位撑出，M3 的触摸映射与它同源）；
 *  - 环心行程 = 轨道槽整宽 ⇒ 环心与手指一一对应（拖动不滞后、不越界）；
 *  - 轨道条向槽两侧各延伸一个 r ⇒ 视觉轨道宽 = 滑条宽 − 环外径，环心距轨道两端恒为一个 r：
 *    两端档位时环外缘正好贴轨道端，整颗环永远在轨道内（不会有半个环悬在轨道外）；
 *  - 缺口 = **环外圆本身**（与轨道条做 [PathOperation.Difference]，切缝取环心、落在挖孔圆内不可见）
 *    ⇒ 活动色与未活动色各自贴着环外弧相切，环上下不留月牙空白；
 *  - 圆角端帽（半径 = 轨道半高）与环外圆内切 ⇒ 端帽整段落在挖孔内、被挖掉：环像塞子一样收住轨道端。
 *
 * [levelCount] ≥ 2 时额外画全档等距等大的档位圆点（选中那颗落在环内、被环心实心点盖住，
 * 选中态只由环表达）；连续滑条传 0（默认）即只画轨道与环。
 */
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
        // 归一化位置：alpha28 的 SliderState 暴露 trackRange（valueRange 已废弃），无需调用方重复传值域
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

/**
 * 空心环 DrawScope 版（连续滑条与离散档位滑条的环都由它画，与空心环直径/描边/实心点同一套尺寸）：
 * 18dp 外径 = 描边外缘，3dp 描边圆心落在半径 7.5dp 处，中心 9dp 实心点。
 */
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

/**
 * 档位圆点落点/标签落点（滑条局部 px）：槽起点 = 一个环外径，再叠轨道槽整宽的等分。
 * 与 [HollowSliderTrack] 的环心口径同源（环心 = 2r + f×(滑条宽 − 4r)），故点、环、文字必然重合。
 */
internal fun hollowTrackCenterX(fraction: Float, sliderWidth: Float, radius: Float): Float =
    2f * radius + fraction * (sliderWidth - 4f * radius)

/** 档位圆点层（离散档位滑条专有）：全档等距等大，选中那颗落在环内、被环心实心点盖住。 */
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

/**
 * 环外圆的挖孔路径（缺口 = 环脚印本身）：轨道条减去它之后边界就是环外弧，
 * 填充/未活动色因此贴着环外缘相切。半径必须与 [drawHollowRing] 的环外缘同值，
 * 否则同色相切处会漏 1px 缝。
 */
private fun hollowRingCutPath(ringX: Float, centerY: Float, radius: Float): Path = Path().apply {
    addOval(Rect(ringX - radius, centerY - radius, ringX + radius, centerY + radius))
}

/**
 * 轨道条路径：[startX, endX] 横向区间；左右两端各自指定圆角（0 = 平口），再减去 [cut]（环外圆）。
 * [startX]/[endX] 取环心即可，切缝落在挖孔圆内不可见。
 */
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