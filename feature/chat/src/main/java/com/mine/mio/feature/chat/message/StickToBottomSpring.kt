package com.mine.mio.feature.chat.message

import kotlin.math.exp
import kotlin.math.floor

// 正向列表速度惯性阻尼弹簧追底引擎（对齐 Vercel / StackBlitz use-stick-to-bottom 物理模型）：
// - 过阻尼质量-弹簧-阻尼系统（k=130, c=28, m=1.25 ⇒ ζ = 28 / (2 * sqrt(130 * 1.25)) ≈ 1.10 > 1），
//   等效 Vercel 默认（damping=0.7, stiffness=0.05, mass=1.25），起步柔和、零过冲回弹；
// - 小数像素累积桶（accumulatedPx）：按帧累加物理步长，凑够整数像素再输出给 LazyColumn，余数留桶续算，
//   彻底移除按帧写死的最小保底步长，保证 60Hz / 90Hz / 120Hz 收口速度曲线一致、尾段柔和落停；
// - 短暂空帧自然阻尼滑行（decay）：贴底后短窗内不瞬间砍零动量，避免高频换行的急启急停顿挫；
// - 用户触摸/手势/展开/切页瞬间调用 reset() 清零动量与累积桶，绝不抢手。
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
        val force = stiffness * overhangPx - damping * velocityPxPerSec
        val nextVelocity = (velocityPxPerSec + (force / mass) * dt).coerceAtLeast(0f)
        val rawStep = nextVelocity * dt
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
        velocityPxPerSec = if (overhangPx - emitPx <= SettleThresholdPx && nextVelocity < REST_VELOCITY_PX_PER_SEC) {
            0f
        } else {
            nextVelocity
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
        private const val REST_VELOCITY_PX_PER_SEC = RestVelocityPxPerSec
        private const val MIN_STEP_DT_SEC = 0.001f
        private const val MAX_STEP_DT_SEC = 0.033f
    }
}
