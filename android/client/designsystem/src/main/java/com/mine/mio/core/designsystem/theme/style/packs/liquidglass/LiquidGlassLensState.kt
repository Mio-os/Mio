package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.animation.core.Animatable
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
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.springSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

// 液态玻璃水滴透镜统一物理参数（对齐 FlClash NavigationDock / iOS UIKit 语义）：
// 按下即鼓起，快速轻点抬手时保持鼓起滑完整个路程，等抵达目标槽位后再柔和落平。
private const val GlassLiftSnapThreshold = 0.85f
private const val GlassLensArrivalEpsilon = 0.04f
private const val GlassLiftStallDropMs = 450L
private const val GlassLiftUpDamping = 0.72f
private const val GlassLiftUpStiffness = 360f
private const val GlassLiftDropDamping = 0.80f
private const val GlassLiftDropStiffness = 340f

@Stable
internal class GlassLensLiftState internal constructor(
    private val scope: CoroutineScope,
    initialTarget: Float,
    internal var upSpec: FiniteAnimationSpec<Float>,
    internal var dropSpec: FiniteAnimationSpec<Float>,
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
internal fun rememberGlassLensLift(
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
