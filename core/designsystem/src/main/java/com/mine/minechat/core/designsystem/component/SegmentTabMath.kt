package com.mine.minechat.core.designsystem.component

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sin

/** 指示器的一段跨度（窗口内坐标，px）。 */
internal data class TabSpan(val left: Float, val right: Float) {
    val width: Float get() = right - left
}

/**
 * 页签位置与形变的**纯数学**（无 Compose 依赖，故可纯 JVM 测）。
 *
 * ## 形态 = elastic（拉伸），不是「整格平移 + 定时器」
 *
 * 公式与 Material Components 的 `ElasticTabIndicatorInterpolator`、Flutter 的
 * `TabIndicatorAnimation.elastic` **同源**：
 *
 * ```
 * u  = 从出发格到目标格的进度（0..1）
 * dec(u) = sin(πu/2)          // 领先边：ease-out，先冲出去
 * δ(u)   = dec(u) − u         // 相对线性位置的扩张量（≥0，峰值 ≈ 0.207 格距）
 * 指示器 = [线性位置 − δ, 线性位置 + 一格 + δ]
 * ```
 *
 * 展开后就是「**以线性位置为中心、向两侧对称扩张**」：到达中途被拉长到 一格 + ≈0.414 格距，
 * 到站 δ=0 收回整格。TabLayout 与 Flutter 用两条边不同缓动算出来的结果，与这条等价。
 *
 * ## 三条不变式（单测守住）
 *
 * 1. `u = 0` / `u = 1` 时 δ = 0 ⇒ **静止永远精确对齐**，不需要「到站再修」；
 * 2. `u = 0.5` 时宽度 = 一格 + 0.414 格距 ⇒ 看得见「被拉长」；
 * 3. 扩张量与方向**连续混合**（`w = (direction + 1) / 2`）⇒ 手指拖到一半反向时，
 *    扩张量平滑过渡，指示器不会横向跳半格。
 */
internal object SegmentTabMath {

    /** 相对线性位置的最大扩张系数（格距的 20.7%，两侧合计 41.4%）。 */
    const val MaxStretchFactor = 0.2071f

    /** 松手吸附的甩动阈值（px/s）：超过就按方向多走一格。 */
    const val SettleFlingVelocity = 600f

    /**
     * 气泡横拖：手指位移（px）→ 位置增量（页）。
     *
     * **拖滑块语义**：手指走一格 = 一页（除以格距），向右为前进。
     * 旧实现复用「拖内容」的 `scrollable`，方向相反、尺度差约 3 倍（一格 ≈ 0.32 页），
     * 表现为「手指到了、气泡没到，松手还弹回去」。
     */
    fun dragDeltaPages(deltaPx: Float, stridePx: Float): Float =
        if (stridePx <= 0f) 0f else deltaPx / stridePx

    /**
     * 松手吸附目标页：甩动（|速度| > [SettleFlingVelocity]）按方向多走一格，否则就近取整。
     * 越界由调用方（Pager 自己会夹）兜底。
     */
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

    /** 某格的文字高亮权重：0 = 未选中色、1 = 选中色，中间连续插值。 */
    fun emphasis(position: Float, index: Int): Float =
        (1f - abs(position - index)).coerceIn(0f, 1f)

    /** ease-out sine：起步快、收尾慢（**领先边**的走法）。 */
    fun decelerate(progress: Float): Float = sin(PI.toFloat() * progress / 2f)

    /**
     * 相对线性位置的扩张量系数（0..[MaxStretchFactor]）。
     *
     * `δ(u) = dec(u) − u`：u=0/1 时为 0（收到整格），u≈0.5 附近最大。
     */
    fun stretchFactor(progress: Float): Float {
        val u = progress.coerceIn(0f, 1f)
        return (decelerate(u) - u).coerceAtLeast(0f)
    }

    /**
     * 指示器跨度（窗口内坐标，px）。
     *
     * @param localPos 窗口内连续位置（如 1.37）
     * @param stridePx 格距 = 格宽 + 间距
     * @param slotPx 单格宽
     * @param direction 行进方向 `[-1, 1]`：+1 = 向右、−1 = 向左；0.5 附近 = 换向过渡
     */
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
