package com.mine.minechat.feature.pets.model

import com.arkueid.alive2d.Live2DModel
import com.arkueid.alive2d.MotionPriority
import kotlin.random.Random

/**
 * 每帧模型驱动：站桩 + 25~35s 定时随机动作 + 渐进回正 + 呼吸/眨眼/注视/表情/物理/口型。
 * 点击宠物不再直接触发随机动作，改为由宿主展开快捷任务轮盘。
 */
internal class PetMotionScheduler(private val volume: () -> Float) {
    private var motionGroupsLoaded = false
    private var hasMotions = false
    private var idleGroup: String? = null
    private var wasPlayingMotion = false
    private var returningToDefault = false
    private var idleSeconds = 0f
    private var nextAutoMotionAt = randomAutoDelay()
    private var lips: List<MouthParameter> = emptyList()
    private var mouth = 0f

    fun reset(model: Live2DModel, declaredMouthParams: List<String>) {
        motionGroupsLoaded = false
        hasMotions = false
        idleGroup = null
        wasPlayingMotion = false
        returningToDefault = false
        idleSeconds = 0f
        nextAutoMotionAt = randomAutoDelay()
        mouth = 0f
        lips = resolveMouthParameters(model, declaredMouthParams)
    }

    fun step(model: Live2DModel, rawDeltaSeconds: Float) {
        ensureMotionGroups(model)
        val delta = rawDeltaSeconds.coerceIn(0f, MaxDeltaSeconds)

        var motionUpdated = false
        model.loadParameters()
        if (model.isMotionFinished) {
            if (wasPlayingMotion) {
                wasPlayingMotion = false
                returningToDefault = true
                idleSeconds = 0f
                nextAutoMotionAt = randomAutoDelay()
            }
            if (returningToDefault && model.updateReturnToDefault(delta)) {
                returningToDefault = false
            }
            if (hasMotions) {
                idleSeconds += delta
                if (idleSeconds >= nextAutoMotionAt) {
                    idleSeconds = 0f
                    nextAutoMotionAt = randomAutoDelay()
                    returningToDefault = false
                    model.startRandomMotion(idleGroup, MotionPriority.IDLE)
                }
            }
        } else {
            wasPlayingMotion = true
            returningToDefault = false
            motionUpdated = model.updateMotion(delta)
        }
        model.saveParameters()

        if (!motionUpdated) model.updateBlink(delta)
        model.updateBreath(delta)
        model.updateDrag(delta)
        model.updateExpression(delta)
        model.updatePhysics(delta)
        model.updatePose(delta)
        applyMouth(model)
    }

    private fun ensureMotionGroups(model: Live2DModel) {
        if (motionGroupsLoaded) return
        motionGroupsLoaded = true
        val groups = runCatching { model.motions?.keys }.getOrNull().orEmpty()
        hasMotions = groups.isNotEmpty()
        idleGroup = groups.firstOrNull { it.equals("idle", ignoreCase = true) }
    }

    private fun applyMouth(model: Live2DModel) {
        if (lips.isEmpty()) return
        mouth += (volume().coerceIn(0f, 1f) - mouth) * MouthResponse
        if (mouth <= MouthSilence) return
        lips.forEach { param ->
            model.setParameterValue(param.index, param.rest + param.travel * mouth)
        }
    }

    private fun resolveMouthParameters(model: Live2DModel, declared: List<String>): List<MouthParameter> {
        val ids = model.parameterIds
        return mouthParameterIndexes(ids.asList(), declared).map { index ->
            val rest = model.getParameterDefaultValue(index)
            MouthParameter(index, rest, model.getParameterMaximumValue(index) - rest)
        }
    }

    private fun randomAutoDelay(): Float =
        Random.nextFloat() * (AutoMotionMaxSeconds - AutoMotionMinSeconds) + AutoMotionMinSeconds
}

internal fun mouthParameterIndexes(available: List<String>, declared: List<String>): List<Int> {
    val valid = declared.map(available::indexOf).filter { it >= 0 }.distinct()
    return valid.ifEmpty { listOf(available.indexOf("ParamMouthOpenY")).filter { it >= 0 } }
}

private data class MouthParameter(val index: Int, val rest: Float, val travel: Float)

private const val MaxDeltaSeconds = 0.1f
private const val AutoMotionMinSeconds = 25f
private const val AutoMotionMaxSeconds = 35f
private const val MouthResponse = 0.48f
private const val MouthSilence = 0.002f
