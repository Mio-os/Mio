package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.springSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp

// 液态玻璃水滴透镜统一物理参数（对齐 FlClash NavigationDock / iOS UIKit 语义）：
// 按下即鼓起，快速轻点抬手时保持鼓起滑完整个路程，等抵达目标槽位后再柔和落平。
private const val GlassLiftSnapThreshold = 0.85f
private const val GlassLensArrivalEpsilon = 0.04f
private const val GlassLiftStallDropMs = 450L
private const val DragSpringOmega = 30f // 临界阻尼角频率（≈ stiffness 900），120Hz 跟手无超调
private const val DragSpringRestEpsilon = 0.001f
private const val MaxSpringStepSec = 0.05f
private const val GlassLiftUpDamping = 0.72f
private const val GlassLiftUpStiffness = 360f
private const val GlassLiftDropDamping = 0.80f
private const val GlassLiftDropStiffness = 340f
private val DefaultGlassLiftUpSpec: FiniteAnimationSpec<Float> =
    StyleMotionTokens().springSpec(dampingRatio = GlassLiftUpDamping, stiffness = GlassLiftUpStiffness)
private val DefaultGlassLiftDropSpec: FiniteAnimationSpec<Float> =
    StyleMotionTokens().springSpec(dampingRatio = GlassLiftDropDamping, stiffness = GlassLiftDropStiffness)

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

@Stable
class GlassLensLiftState internal constructor(
    private val scope: CoroutineScope,
    initialTarget: Float,
    internal var upSpec: FiniteAnimationSpec<Float> = DefaultGlassLiftUpSpec,
    internal var dropSpec: FiniteAnimationSpec<Float> = DefaultGlassLiftDropSpec,
) {
    val pressProgress = Animatable(0f)
    internal var holding by mutableStateOf(false)
    internal var dropping by mutableStateOf(false)
    internal var expectedTarget by mutableFloatStateOf(initialTarget)
    private var pressJob: Job? = null

    fun onPressDown() {
        holding = true
        dropping = false
        pressJob?.cancel()
        pressJob = scope.launch { pressProgress.animateTo(1f, upSpec) }
    }

    fun expectTarget(target: Float) {
        expectedTarget = target
    }

    fun onPressRelease() {
        if (!holding) return
        holding = false
        dropping = true
    }

    // 独立子 Job 驱动落平：避免与 onPressDown 的 animateTo(1f) 争用 Animatable 互斥锁时
    // 抛出 CancellationException 杀掉外层 LaunchedEffect 观察循环（快速连点永久撑宽根因）。
    internal fun triggerDrop() {
        if (holding || !dropping) return
        dropping = false
        pressJob?.cancel()
        pressJob = scope.launch { pressProgress.animateTo(0f, dropSpec) }
    }

    internal fun shouldDrop(currentPos: Float): Boolean =
        !holding &&
            dropping &&
            pressProgress.value >= GlassLiftSnapThreshold &&
            abs(currentPos - expectedTarget) <= GlassLensArrivalEpsilon
}

// 创建并驱动页面/导航栏通用的液态玻璃水滴抬落控制器：
// currentPos = 透镜当前连续位置；settledTarget = 外部当前选中目标位置（用于外部切页时同步基准）。
@Composable
fun rememberGlassLensLift(
    currentPos: () -> Float,
    settledTarget: Float,
): GlassLensLiftState {
    val scope = rememberCoroutineScope()
    val motion = LocalMioStyleKit.current.tokens.motion
    val reducedMotion = LocalReducedMotion.current
    val resolvedUpSpec = motion.springSpec<Float>(
        dampingRatio = GlassLiftUpDamping,
        stiffness = GlassLiftUpStiffness,
        reducedMotion = reducedMotion,
    )
    val resolvedDropSpec = motion.springSpec<Float>(
        dampingRatio = GlassLiftDropDamping,
        stiffness = GlassLiftDropStiffness,
        reducedMotion = reducedMotion,
    )
    val state = remember(scope) {
        GlassLensLiftState(scope, settledTarget, resolvedUpSpec, resolvedDropSpec)
    }
    SideEffect {
        state.upSpec = resolvedUpSpec
        state.dropSpec = resolvedDropSpec
    }
    val latestPos by rememberUpdatedState(currentPos)

    LaunchedEffect(settledTarget) {
        if (!state.holding) {
            state.expectedTarget = settledTarget
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.shouldDrop(latestPos()) }.collect { ready ->
            if (ready) state.triggerDrop()
        }
    }
    // 静止兜底：松手后若目标错位、手势被取消或页位已停稳，超时自动落平，绝不永久停在撑宽态
    LaunchedEffect(state, state.holding, state.dropping) {
        if (state.holding || !state.dropping) return@LaunchedEffect
        snapshotFlow { latestPos() }.collectLatest { pos ->
            delay(GlassLiftStallDropMs)
            state.expectedTarget = pos
            state.triggerDrop()
        }
    }
    return state
}
