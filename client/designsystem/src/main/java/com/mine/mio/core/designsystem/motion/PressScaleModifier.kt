package com.mine.mio.core.designsystem.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.MotionScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioMotionMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// Emil Kowalski 强 ease-out 曲线：起手瞬时响应、收尾顺滑克制，用于按压回弹与轻浮层显隐。
val MioEaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
private val ExpressivePressScaleSpec: FiniteAnimationSpec<Float> = MotionScheme.expressive().fastSpatialSpec()

// 默认按压缩放与时长（符合 DESIGN.md §7）。
const val DefaultPressScale = 0.97f
const val DefaultPressScaleDurationMs = 140

// 可复用的零 NodeChain 抖动按压缩放原语：
// - 空闲态 scale == 1f 时直接短路 drawContent()，不分配任何 RenderNode / graphicsLayer；
// - 按下与松手走 ContentDrawScope.scale，零重组、零布局重测，且松手回弹完整不被过早拆除；
// - LazyColumn 滑出停用再复用（onDetach → onAttach）自动复位到 1f，绝不永久停在 0.97f。
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = DefaultPressScale,
    durationMs: Int = DefaultPressScaleDurationMs,
    enabled: Boolean = true,
): Modifier = this then PressScaleElement(
    interactionSource = interactionSource,
    pressedScale = sanitizePressedScale(pressedScale),
    durationMs = durationMs.coerceAtLeast(0),
    enabled = enabled,
)

internal fun sanitizePressedScale(raw: Float): Float =
    if (raw.isFinite()) raw.coerceIn(0.5f, 1f) else DefaultPressScale

private data class PressScaleElement(
    val interactionSource: InteractionSource,
    val pressedScale: Float,
    val durationMs: Int,
    val enabled: Boolean,
) : ModifierNodeElement<PressScaleNode>() {
    override fun create(): PressScaleNode = PressScaleNode(
        interactionSource = interactionSource,
        pressedScale = pressedScale,
        durationMs = durationMs,
        enabled = enabled,
    )

    override fun update(node: PressScaleNode) {
        node.updateParams(
            nextSource = interactionSource,
            nextPressedScale = pressedScale,
            nextDurationMs = durationMs,
            nextEnabled = enabled,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "pressScale"
        properties["pressedScale"] = pressedScale
        properties["durationMs"] = durationMs
        properties["enabled"] = enabled
    }
}

private class PressScaleNode(
    private var interactionSource: InteractionSource,
    private var pressedScale: Float,
    private var durationMs: Int,
    private var enabled: Boolean,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val scaleAnim = Animatable(1f)
    private var collectJob: Job? = null
    private var animJob: Job? = null
    private val activePresses = HashSet<PressInteraction.Press>()
    private var lastTarget: Float = 1f

    override fun onAttach() {
        activePresses.clear()
        lastTarget = 1f
        if (scaleAnim.value != 1f) {
            animJob?.cancel()
            animJob = coroutineScope.launch { scaleAnim.snapTo(1f) }
        }
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        animJob?.cancel()
        animJob = null
        activePresses.clear()
        lastTarget = 1f
    }

    fun updateParams(
        nextSource: InteractionSource,
        nextPressedScale: Float,
        nextDurationMs: Int,
        nextEnabled: Boolean,
    ) {
        val sourceChanged = nextSource !== interactionSource
        val enabledChanged = nextEnabled != enabled
        val targetChanged = nextPressedScale != pressedScale
        interactionSource = nextSource
        pressedScale = nextPressedScale
        durationMs = nextDurationMs
        enabled = nextEnabled

        if (!isAttached) return
        if (sourceChanged) {
            activePresses.clear()
            startCollecting()
            animateToTarget(1f)
        } else if (enabledChanged || (targetChanged && activePresses.isNotEmpty())) {
            animateToTarget(currentTargetScale())
        }
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        activePresses.add(interaction)
                        animateToTarget(currentTargetScale())
                    }
                    is PressInteraction.Release -> {
                        activePresses.remove(interaction.press)
                        animateToTarget(currentTargetScale())
                    }
                    is PressInteraction.Cancel -> {
                        activePresses.remove(interaction.press)
                        animateToTarget(currentTargetScale())
                    }
                }
            }
        }
    }

    private fun currentTargetScale(): Float =
        if (enabled && activePresses.isNotEmpty()) pressedScale else 1f

    private fun animateToTarget(target: Float) {
        if (target == lastTarget && (scaleAnim.value == target || animJob?.isActive == true)) return
        lastTarget = target
        animJob?.cancel()
        animJob = coroutineScope.launch {
            if (durationMs == 0) {
                scaleAnim.snapTo(target)
            } else {
                val isExpressive = currentValueOf(LocalMioStyleKit).motionMode == MioMotionMode.Expressive
                val spec: FiniteAnimationSpec<Float> = if (isExpressive) {
                    ExpressivePressScaleSpec
                } else {
                    tween(durationMillis = durationMs, easing = MioEaseOut)
                }
                scaleAnim.animateTo(
                    targetValue = target,
                    animationSpec = spec,
                )
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val current = scaleAnim.value
        if (current == 1f) {
            drawContent()
            return
        }
        scale(scaleX = current, scaleY = current, pivot = center) {
            this@draw.drawContent()
        }
    }
}
