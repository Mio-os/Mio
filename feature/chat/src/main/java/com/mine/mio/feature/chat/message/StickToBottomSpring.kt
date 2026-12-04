package com.mine.mio.feature.chat.message

// 正向列表速度惯性阻尼弹簧追底引擎（对齐 Vercel / StackBlitz use-stick-to-bottom 物理模型）：
// - 一维临界阻尼质量-弹簧-阻尼系统（damping = 32.5 >= 2 * sqrt(260 * 1) = 32.25），数学上保证零过冲回弹；
// - 连续继承下滑速度 velocityPxPerSec：高速流式持续来新块时无缝加速平滑追底，彻底取代每帧瞬移硬拽；
// - 半隐式欧拉积分 + 33ms 单帧步长封顶 + 0.5px 收敛吸附，适配 60Hz/90Hz/120Hz 全刷新率；
// - 用户触摸/手势/展开/切页瞬间调用 reset() 清零动量，绝不抢手。
internal class StickToBottomSpring(
    private val stiffness: Float = DEFAULT_STIFFNESS,
    private val damping: Float = DEFAULT_DAMPING,
    private val mass: Float = DEFAULT_MASS,
) {
    var velocityPxPerSec: Float = 0f
        private set

    fun reset() {
        velocityPxPerSec = 0f
    }

    /**
     * 计算当前帧应向下滚动的像素步长：
     * @param overhangPx 真实末项底边超出底锚线的像素距离（> 0 表示需要追底）
     * @param dtSec 距离上一 VSYNC 帧的时间间隔（秒）
     */
    fun step(overhangPx: Float, dtSec: Float): Float {
        if (!overhangPx.isFinite() || overhangPx <= 0f) {
            velocityPxPerSec = 0f
            return 0f
        }
        if (overhangPx <= SettleThresholdPx) {
            velocityPxPerSec = 0f
            return overhangPx
        }
        val dt = dtSec.coerceIn(MIN_STEP_DT_SEC, MAX_STEP_DT_SEC)
        val force = stiffness * overhangPx - damping * velocityPxPerSec
        val nextVelocity = (velocityPxPerSec + (force / mass) * dt).coerceAtLeast(0f)
        val rawStep = nextVelocity * dt
        val minProgress = minOf(overhangPx, MIN_PROGRESS_PX)
        val stepPx = rawStep.coerceAtLeast(minProgress).coerceAtMost(overhangPx)
        velocityPxPerSec = if (overhangPx - stepPx <= SettleThresholdPx) 0f else nextVelocity
        return stepPx
    }

    companion object {
        const val DEFAULT_STIFFNESS = 260f
        const val DEFAULT_DAMPING = 32.5f
        const val DEFAULT_MASS = 1f
        const val SettleThresholdPx = 0.5f
        const val DefaultFrameDtSec = 1f / 60f
        private const val MIN_STEP_DT_SEC = 0.001f
        private const val MAX_STEP_DT_SEC = 0.033f
        private const val MIN_PROGRESS_PX = 0.5f
    }
}
