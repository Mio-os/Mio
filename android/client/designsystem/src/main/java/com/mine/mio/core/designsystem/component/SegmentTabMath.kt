package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sin

// 指示器的一段跨度（窗口内坐标，px）
data class TabSpan(val left: Float, val right: Float) {
    val width: Float get() = right - left
}

// 页签位置与形变的纯数学（无 Compose 依赖，可纯 JVM 测）：
// elastic 形态 = 以线性位置为中心向两侧对称扩张，扩张量随方向连续混合、换向不跳
object SegmentTabMath {

    // 相对线性位置的最大扩张系数（格距的 20.7%，两侧合计 41.4%）
    const val MaxStretchFactor = 0.2071f

    // 松手吸附的甩动阈值（px/s）：超过就按方向多走一格
    const val SettleFlingVelocity = 600f

    // 气泡横拖：手指位移（px）→ 位置增量（页），拖滑块语义（手指走一格 = 一页）
    fun dragDeltaPages(deltaPx: Float, stridePx: Float): Float =
        if (stridePx <= 0f) 0f else deltaPx / stridePx

    // 松手吸附目标页：甩动按方向多走一格，否则就近取整；越界由调用方兜底
    fun settlePage(position: Float, velocityPxPerSec: Float, stridePx: Float): Int {
        if (stridePx <= 0f) return position.roundToIntSafe()
        val target = when {
            velocityPxPerSec > SettleFlingVelocity -> floor(position) + 1f
            velocityPxPerSec < -SettleFlingVelocity -> ceil(position) - 1f
            else -> round(position)
        }
        return target.roundToIntSafe()
    }

    private fun Float.roundToIntSafe(): Int = round(this).toInt()

    // 某格的文字高亮权重：0 = 未选中色、1 = 选中色，中间连续插值
    fun emphasis(position: Float, index: Int): Float =
        (1f - abs(position - index)).coerceIn(0f, 1f)

    // ease-out sine：起步快、收尾慢（领先边的走法）
    fun decelerate(progress: Float): Float = sin(PI.toFloat() * progress / 2f)

    // 相对线性位置的扩张量系数：δ(u) = dec(u) − u，u=0/1 时为 0，中途最大
    fun stretchFactor(progress: Float): Float {
        val u = progress.coerceIn(0f, 1f)
        return (decelerate(u) - u).coerceAtLeast(0f)
    }

    // 指示器跨度（窗口内坐标，px）：direction 为行进方向 [-1,1]
    fun indicatorSpan(
        localPos: Float,
        stridePx: Float,
        slotPx: Float,
        direction: Float,
    ): TabSpan {
        val base = floor(localPos)
        val fraction = (localPos - base).coerceIn(0f, 1f)
        // 向右：进度 = 小数部分；向左：进度从 ceil 往下算 ⇒ 1 − 小数部分
        val progressRight = fraction
        val progressLeft = 1f - fraction
        val stretchRight = stretchFactor(progressRight)
        val stretchLeft = stretchFactor(progressLeft)
        // 方向连续混合（w=1 向右 / w=0 向左）：换向中途不跳
        val w = (direction.coerceIn(-1f, 1f) + 1f) / 2f
        val stretch = (stretchLeft + (stretchRight - stretchLeft) * w) * stridePx

        val center = localPos * stridePx + slotPx / 2f
        val half = slotPx / 2f
        return TabSpan(
            left = center - half - stretch,
            right = center + half + stretch,
        )
    }
}

// 方向平滑系数（0..1）：越大越跟手、越小越稳；每帧按此逼近瞬时方向
private const val DirectionSmoothing = 0.35f
// 方向饱和尺度（页/帧）：瞬时方向先按它归一化到 -1..1，再平滑
private const val DirectionFullScale = 0.06f
// 方向收敛阈值：低于它不再写状态——否则残差会一帧帧请求下一帧（静置时白烧动画）
private const val DirectionEpsilon = 0.002f

// 行进方向（[-1, 1]，指数平滑）：拉伸形态的方向来源；连续权重换向无跳，收敛后不再写状态
@Composable
fun rememberTabDirection(position: Float): Float {
    var last by remember { mutableFloatStateOf(position) }
    val direction = remember { mutableFloatStateOf(1f) }
    SideEffect {
        val delta = position - last
        last = position
        val instant = (delta / DirectionFullScale).coerceIn(-1f, 1f)
        val next = direction.floatValue + (instant - direction.floatValue) * DirectionSmoothing
        val settled = if (abs(next) < DirectionEpsilon) 0f else next
        if (abs(settled - direction.floatValue) > DirectionEpsilon) direction.floatValue = settled
    }
    return direction.floatValue
}
