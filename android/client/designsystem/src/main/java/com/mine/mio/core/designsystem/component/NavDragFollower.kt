package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp

private const val DragSpringOmega = 30f // 临界阻尼角频率（≈ stiffness 900），120Hz 跟手无超调
private const val DragSpringRestEpsilon = 0.001f
private const val MaxSpringStepSec = 0.05f

data class SpringStepResult(val position: Float, val velocity: Float)

// 临界阻尼弹簧精确解析步进：任意帧间隔 dt 无条件稳定、零超调，供连续帧循环追手指使用。
fun stepCriticallyDampedSpring(
    position: Float,
    velocity: Float,
    target: Float,
    dtSec: Float,
    omega: Float = DragSpringOmega,
): SpringStepResult {
    val dt = dtSec.coerceIn(0f, MaxSpringStepSec)
    if (dt <= 0f) return SpringStepResult(position, velocity)
    val x0 = position - target
    val decay = exp(-omega * dt)
    val c = velocity + omega * x0
    val nextX = decay * (x0 + c * dt)
    val nextV = decay * (velocity - omega * c * dt)
    return SpringStepResult(position = target + nextX, velocity = nextV)
}

// 连续帧跟手弹簧控制器（对齐 FlClash _Spring）：
// ACTION_MOVE 只原地写 target，由单一不中断的 withFrameNanos 循环逐帧推进，
// 彻底杜绝「每帧 cancel + animateTo 导致首帧 elapsed=0 滑块原地冻死」的陷阱。
@Stable
class GlassDragFollower internal constructor(
    private val scope: CoroutineScope,
    initialPosition: Float,
) {
    var position by mutableFloatStateOf(initialPosition)
        private set
    var target by mutableFloatStateOf(initialPosition)
        private set
    var dragging by mutableStateOf(false)
        private set
    var settling by mutableStateOf(false)
        private set
    private val settleAnim = Animatable(initialPosition)
    private var velocity: Float = 0f
    private var settleJob: Job? = null

    val active: Boolean get() = dragging || settling
    val value: Float get() = if (dragging) position else settleAnim.value

    fun startDrag(currentPosition: Float, initialTarget: Float) {
        settleJob?.cancel()
        settling = false
        position = currentPosition
        target = initialTarget
        velocity = 0f
        dragging = true
    }

    fun moveTo(newTarget: Float) {
        target = newTarget
    }

    internal fun isAtRest(): Boolean =
        abs(position - target) <= DragSpringRestEpsilon && abs(velocity) <= DragSpringRestEpsilon

    internal fun step(dtSec: Float) {
        val next = stepCriticallyDampedSpring(position, velocity, target, dtSec)
        if (abs(next.position - target) <= DragSpringRestEpsilon && abs(next.velocity) <= DragSpringRestEpsilon) {
            position = target
            velocity = 0f
        } else {
            position = next.position
            velocity = next.velocity
        }
    }

    fun settleTo(targetPosition: Float, spec: AnimationSpec<Float> = TabPagerScrollSpec) {
        val from = position
        dragging = false
        settling = true
        velocity = 0f
        settleJob?.cancel()
        settleJob = scope.launch {
            settleAnim.snapTo(from)
            settleAnim.animateTo(targetPosition, spec)
            position = targetPosition
            settling = false
        }
    }

    fun cancelDrag() {
        dragging = false
        velocity = 0f
    }
}

@Composable
fun rememberGlassDragFollower(initialPosition: Float): GlassDragFollower {
    val scope = rememberCoroutineScope()
    val follower = remember(scope) { GlassDragFollower(scope, initialPosition) }
    LaunchedEffect(follower, follower.dragging) {
        if (!follower.dragging) return@LaunchedEffect
        var lastNanos = 0L
        while (follower.dragging) {
            if (follower.isAtRest()) {
                lastNanos = 0L
                snapshotFlow { follower.target to follower.dragging }
                    .first { !follower.dragging || !follower.isAtRest() }
                continue
            }
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dtSec = (frameNanos - lastNanos) / 1_000_000_000f
                    follower.step(dtSec)
                }
                lastNanos = frameNanos
            }
        }
    }
    return follower
}
