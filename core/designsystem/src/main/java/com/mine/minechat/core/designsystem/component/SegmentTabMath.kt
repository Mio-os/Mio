package com.mine.minechat.core.designsystem.component

import kotlin.math.abs

/**
 * 页签位置与形变的**纯数学**（无 Compose 依赖，故可纯 JVM 测）。
 *
 * ## 全部输出只依赖「唯一位置」
 *
 * 位置 = 浮点页坐标（`1.37` = 第 1 页往第 2 页走了 37%）。指示器**不持有自己的位置**：
 * 画在哪、多宽，全由「位置 + 速度」这两个量算出来。
 * 没有第二套状态，也就没有「交接」——这是 2026-10-30 重写的核心（旧双通道写法
 * `progress ?: leftEdge` 在落定那一刻会掉回上一页的基线，于是同一段路被走两遍）。
 *
 * ## 为什么抽成纯函数
 *
 * 公式原先内联在 Composable 里，想测只能在测试里重抄一遍——那种测试是假的
 * （改坏生产代码它照样绿）。抽到这里之后生产与测试调用同一份实现。
 */
internal object SegmentTabMath {

    /** 形变增益：速度 0.1 页/帧 ⇒ 左右各外扩约 0.18 格。 */
    const val StretchGain = 1.8f

    /** 形变上限 = 格宽的 45%：再大就像「贴纸被扯」，不是胶囊拉伸。 */
    const val StretchMaxSlotRatio = 0.45f

    /**
     * 某格的文字高亮权重：0 = 未选中色、1 = 选中色，中间连续插值。
     *
     * 用「离这一格有多近」而不是「是否选中」，拖动过程才会连续变色，
     * 不会出现「指示器到了、颜色还卡在旧的一侧」。
     */
    fun emphasis(position: Float, index: Int): Float =
        (1f - abs(position - index)).coerceIn(0f, 1f)

    /**
     * 指示器左沿（窗口内坐标，px）：位置基底 − 形变。
     *
     * 运动时**向两侧对称外扩**——前缘领先、后缘滞后。向左向右是同一个公式，
     * 不需要方向判定（方向判定是旧写法里最脆的一块：拖到一半反向就判错）。
     */
    fun indicatorLeft(positionLocal: Float, stridePx: Float, stretchPx: Float): Float =
        positionLocal * stridePx - stretchPx

    /** 指示器右沿（窗口内坐标，px）：位置基底 + 一格宽 + 形变（与左沿对称）。 */
    fun indicatorRight(positionLocal: Float, stridePx: Float, slotPx: Float, stretchPx: Float): Float =
        positionLocal * stridePx + slotPx + stretchPx

    /**
     * 形变量（px）= |速度| × 格距 × [StretchGain]，夹在 `[0, 格宽 × StretchMaxSlotRatio]`。
     *
     * 速度用「页/帧」：慢拖时约 0.00x ⇒ 形状基本就是一格（纯插值，与手指同形）；
     * 快甩时 0.1~0.3 ⇒ 明显被拉开，落位时随速度归零自动收口。
     */
    fun stretchPx(speedPagesPerFrame: Float, stridePx: Float, slotPx: Float): Float =
        (abs(speedPagesPerFrame) * stridePx * StretchGain)
            .coerceIn(0f, slotPx * StretchMaxSlotRatio)
}
