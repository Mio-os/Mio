package com.mine.mio.feature.chat.message

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sqrt

// 正向列表速度惯性阻尼弹簧追底引擎（对齐 Vercel / StackBlitz use-stick-to-bottom 物理模型）：
// - 常规带（overhang <= 140px）：过阻尼质量-弹簧-阻尼系统（k=130, c=28, m=1.25 ⇒ ζ ≈ 1.10 > 1），起步柔和、零过冲；
// - 高速增压带（overhang > 140px）：等效刚度随超额距离平滑线性增压并同步维持过阻尼（2ζ = 2.05），压低 1690px/s 级高速吐字滞后；
// - 尾段收口带（overhang <= 16px）：提供柔和最小收口速率，避免最后十余像素拖尾 500ms+ 逐像素爬行；
// - 小数像素累积桶（accumulatedPx）保证 60Hz / 90Hz / 120Hz 收口速度曲线一致；用户触摸/手势/展开瞬间 reset() 清零。
internal class StickToBottomSpring(
    private val stiffness: Float = DEFAULT_STIFFNESS,
    private val damping: Float = DEFAULT_DAMPING,
    private val mass: Float = DEFAULT_MASS,
) {
    var velocityPxPerSec: Float = 0f
        private set

    var accumulatedPx: Float = 0f
        private set

    fun reset() {
        velocityPxPerSec = 0f
        accumulatedPx = 0f
    }

    fun clearAccumulated() {
        accumulatedPx = 0f
    }

    /**
     * 贴底短暂空帧内按阻尼自然衰减速度（不瞬时清零），让紧随其后的新行无缝继承平滑动量。
     */
    fun decay(dtSec: Float) {
        if (velocityPxPerSec <= 0f) return
        val dt = dtSec.coerceIn(MIN_STEP_DT_SEC, MAX_STEP_DT_SEC)
        velocityPxPerSec *= exp(-(damping / mass) * dt)
        if (velocityPxPerSec < REST_VELOCITY_PX_PER_SEC) {
            velocityPxPerSec = 0f
        }
    }

    /**
     * 计算当前帧应向下滚动的像素步长：
     * @param overhangPx 真实末项底边超出底锚线的像素距离（> 0 表示需要追底）
     * @param dtSec 距离上一 VSYNC 帧的时间间隔（秒）
     * @return 本帧实际应推给列表的像素值；若正在小数桶内累积（< 1px），可返回 0f 等待下帧合批
     */
    fun step(overhangPx: Float, dtSec: Float): Float {
        if (!overhangPx.isFinite() || overhangPx <= 0f) {
            accumulatedPx = 0f
            return 0f
        }
        if (overhangPx <= SettleThresholdPx) {
            accumulatedPx = 0f
            return overhangPx
        }
        val dt = dtSec.coerceIn(MIN_STEP_DT_SEC, MAX_STEP_DT_SEC)
        // 高速增压带阻尼率 c/m 最高 ~55 s⁻¹，单步 dt > 18ms 会令显式欧拉发生速度归零锯齿震荡；
        // 按 <= 8ms 子步做半隐式欧拉积分（c/m * subDt <= 0.44 < 1），掉帧 20~33ms 依然单调平滑无过冲。
        val substeps = ceil(dt / SUBSTEP_MAX_DT_SEC).toInt().coerceIn(1, MAX_SUBSTEPS)
        val subDt = dt / substeps
        var remaining = overhangPx
        var velocity = velocityPxPerSec
        var rawStep = 0f
        var appliedTailFloor = false
        for (i in 0 until substeps) {
            if (remaining <= 0f) break
            val effectiveStiffness: Float
            val effectiveDamping: Float
            if (remaining > BOOST_THRESHOLD_PX) {
                effectiveStiffness = (stiffness + BOOST_STIFFNESS_PER_PX * (remaining - BOOST_THRESHOLD_PX))
                    .coerceAtMost(BOOST_MAX_STIFFNESS)
                effectiveDamping = maxOf(damping, OVERDAMPED_TWO_ZETA * sqrt(effectiveStiffness * mass))
            } else {
                effectiveStiffness = stiffness
                effectiveDamping = damping
            }
            val force = effectiveStiffness * remaining - effectiveDamping * velocity
            velocity = (velocity + (force / mass) * subDt).coerceAtLeast(0f)
            if (remaining <= TAIL_SETTLE_THRESHOLD_PX && velocity < TAIL_SETTLE_MIN_VELOCITY_PX_PER_SEC) {
                velocity = TAIL_SETTLE_MIN_VELOCITY_PX_PER_SEC
                appliedTailFloor = true
            }
            val subStep = (velocity * subDt).coerceAtMost(remaining)
            rawStep += subStep
            remaining = (remaining - subStep).coerceAtLeast(0f)
        }
        accumulatedPx += rawStep
        val emitPx = when {
            accumulatedPx >= overhangPx -> {
                accumulatedPx = 0f
                overhangPx
            }
            accumulatedPx >= 1f -> {
                val whole = floor(accumulatedPx)
                accumulatedPx -= whole
                whole
            }
            else -> 0f
        }
        velocityPxPerSec = if (overhangPx - emitPx <= SettleThresholdPx && (appliedTailFloor || velocity < REST_VELOCITY_PX_PER_SEC)) {
            0f
        } else {
            velocity
        }
        return emitPx
    }

    companion object {
        const val DEFAULT_STIFFNESS = 130f
        const val DEFAULT_DAMPING = 28f
        const val DEFAULT_MASS = 1.25f
        const val SettleThresholdPx = 0.5f
        const val DefaultFrameDtSec = 1f / 60f
        const val IdleCoastWindowSec = 0.06f
        const val RestVelocityPxPerSec = 2f
        private const val BOOST_THRESHOLD_PX = 140f
        private const val BOOST_STIFFNESS_PER_PX = 6f
        private const val BOOST_MAX_STIFFNESS = 900f
        private const val OVERDAMPED_TWO_ZETA = 2.05f
        private const val TAIL_SETTLE_THRESHOLD_PX = 16f
        private const val TAIL_SETTLE_MIN_VELOCITY_PX_PER_SEC = 110f
        private const val REST_VELOCITY_PX_PER_SEC = RestVelocityPxPerSec
        private const val MIN_STEP_DT_SEC = 0.001f
        private const val MAX_STEP_DT_SEC = 0.033f
        private const val SUBSTEP_MAX_DT_SEC = 0.008f
        private const val MAX_SUBSTEPS = 5
    }
}
