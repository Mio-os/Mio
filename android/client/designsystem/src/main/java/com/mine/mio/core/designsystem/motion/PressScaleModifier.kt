package com.mine.mio.core.designsystem.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.MotionScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.util.lerp
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// Emil Kowalski 强 ease-out 曲线：起手瞬时响应、收尾顺滑克制，用于按压回弹与轻浮层显隐。
val MioEaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
private val ExpressivePressScaleSpec: FiniteAnimationSpec<Float> = MotionScheme.expressive().fastSpatialSpec()

// 默认按压缩放与时长（符合 DESIGN.md §7）。
const val DefaultPressScale = 0.97f
const val DefaultPressScaleDurationMs = 140
private const val MinPressScale = 0.5f
private const val FlipInsetPressedScale = 0.985f
private const val FlipInsetScrimAlpha = 0.04f
private val FlipInsetSinkDp = 1.dp

/**
 * 开放式按压反馈原语：按当前 `LocalMioStyleKit.current.tokens.motion.pressFeedback` 与 `LocalReducedMotion.current`
 * 分发 5 种按压协议（Scale / FlipInset / HardOffset / InvertFlash / None），零重组、零布局重测，
 * 且在 `onDetach → onAttach` 时自动复位，绝不卡死在按压态。
 */
fun Modifier.mioPressFeedback(
    interactionSource: InteractionSource,
    durationMs: Int = DefaultPressScaleDurationMs,
    enabled: Boolean = true,
    feedbackOverride: PressFeedback? = null,
    pressedScaleOverride: Float? = null,
): Modifier = this then PressFeedbackElement(
    interactionSource = interactionSource,
    durationMs = durationMs.coerceAtLeast(0),
    enabled = enabled,
    feedbackOverride = feedbackOverride,
    pressedScaleOverride = pressedScaleOverride?.let(::sanitizePressedScale),
)

// 兼容签名：内部统一委派至开放式 mioPressFeedback，确保全仓既有调用点平滑升级零破坏。
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = DefaultPressScale,
    durationMs: Int = DefaultPressScaleDurationMs,
    enabled: Boolean = true,
): Modifier = mioPressFeedback(
    interactionSource = interactionSource,
    durationMs = durationMs,
    enabled = enabled,
    pressedScaleOverride = if (pressedScale != DefaultPressScale) pressedScale else null,
)

internal fun sanitizePressedScale(raw: Float): Float =
    if (raw.isFinite()) raw.coerceIn(MinPressScale, 1f) else DefaultPressScale

private data class PressFeedbackElement(
    val interactionSource: InteractionSource,
    val durationMs: Int,
    val enabled: Boolean,
    val feedbackOverride: PressFeedback?,
    val pressedScaleOverride: Float?,
) : ModifierNodeElement<PressFeedbackNode>() {
    override fun create(): PressFeedbackNode = PressFeedbackNode(
        interactionSource = interactionSource,
        durationMs = durationMs,
        enabled = enabled,
        feedbackOverride = feedbackOverride,
        pressedScaleOverride = pressedScaleOverride,
    )

    override fun update(node: PressFeedbackNode) {
        node.updateParams(
            nextSource = interactionSource,
            nextDurationMs = durationMs,
            nextEnabled = enabled,
            nextFeedbackOverride = feedbackOverride,
            nextPressedScaleOverride = pressedScaleOverride,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "mioPressFeedback"
        properties["durationMs"] = durationMs
        properties["enabled"] = enabled
        properties["feedbackOverride"] = feedbackOverride
        properties["pressedScaleOverride"] = pressedScaleOverride
    }
}

private class PressFeedbackNode(
    private var interactionSource: InteractionSource,
    private var durationMs: Int,
    private var enabled: Boolean,
    private var feedbackOverride: PressFeedback?,
    private var pressedScaleOverride: Float?,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private val progressAnim = Animatable(0f)
    private var collectJob: Job? = null
    private var animJob: Job? = null
    private val activePresses = HashSet<PressInteraction.Press>()
    private var lastTarget: Float = 0f

    override fun onAttach() {
        activePresses.clear()
        lastTarget = 0f
        if (progressAnim.value != 0f) {
            animJob?.cancel()
            animJob = coroutineScope.launch { progressAnim.snapTo(0f) }
        }
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        animJob?.cancel()
        animJob = null
        activePresses.clear()
        lastTarget = 0f
    }

    fun updateParams(
        nextSource: InteractionSource,
        nextDurationMs: Int,
        nextEnabled: Boolean,
        nextFeedbackOverride: PressFeedback?,
        nextPressedScaleOverride: Float?,
    ) {
        val sourceChanged = nextSource !== interactionSource
        val enabledChanged = nextEnabled != enabled
        val feedbackChanged = nextFeedbackOverride != feedbackOverride ||
            nextPressedScaleOverride != pressedScaleOverride
        interactionSource = nextSource
        durationMs = nextDurationMs
        enabled = nextEnabled
        feedbackOverride = nextFeedbackOverride
        pressedScaleOverride = nextPressedScaleOverride

        if (!isAttached) return
        if (sourceChanged) {
            activePresses.clear()
            startCollecting()
            animateToTarget(0f)
        } else if (enabledChanged || (feedbackChanged && activePresses.isNotEmpty())) {
            animateToTarget(currentTargetProgress())
        }
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        activePresses.add(interaction)
                        animateToTarget(currentTargetProgress())
                    }
                    is PressInteraction.Release -> {
                        activePresses.remove(interaction.press)
                        animateToTarget(currentTargetProgress())
                    }
                    is PressInteraction.Cancel -> {
                        activePresses.remove(interaction.press)
                        animateToTarget(currentTargetProgress())
                    }
                }
            }
        }
    }

    private fun currentTargetProgress(): Float =
        if (enabled && activePresses.isNotEmpty()) 1f else 0f

    private fun resolveFeedback(): PressFeedback =
        feedbackOverride ?: currentValueOf(LocalMioStyleKit).tokens.motion.pressFeedback

    private fun animateToTarget(rawTarget: Float) {
        val reducedMotion = currentValueOf(LocalReducedMotion)
        val motion = currentValueOf(LocalMioStyleKit).tokens.motion
        val feedback = feedbackOverride ?: motion.pressFeedback
        val target = if (reducedMotion || feedback is PressFeedback.None) 0f else rawTarget
        if (target == lastTarget && (progressAnim.value == target || animJob?.isActive == true)) return
        lastTarget = target
        animJob?.cancel()
        animJob = coroutineScope.launch {
            val instant = reducedMotion ||
                durationMs == 0 ||
                motion.paradigm == MotionParadigm.Instant ||
                feedback is PressFeedback.HardOffset ||
                feedback is PressFeedback.InvertFlash ||
                feedback is PressFeedback.None
            if (instant) {
                progressAnim.snapTo(target)
            } else {
                val spec: FiniteAnimationSpec<Float> =
                    if (motion.paradigm == MotionParadigm.Expressive && feedback is PressFeedback.Scale) {
                        ExpressivePressScaleSpec
                    } else {
                        tween(durationMillis = durationMs, easing = MioEaseOut)
                    }
                progressAnim.animateTo(
                    targetValue = target,
                    animationSpec = spec,
                )
            }
        }
    }

    private fun ContentDrawScope.sanitizeOffsetPx(raw: Dp): Float =
        if (raw.isSpecified && raw.value.isFinite()) raw.toPx() else 0f

    override fun ContentDrawScope.draw() {
        if (currentValueOf(LocalReducedMotion)) {
            drawContent()
            return
        }
        val progress = progressAnim.value
        if (progress == 0f) {
            drawContent()
            return
        }
        when (val feedback = resolveFeedback()) {
            is PressFeedback.Scale -> {
                val targetScale = sanitizePressedScale(pressedScaleOverride ?: feedback.factor)
                val currentScale = lerp(1f, targetScale, progress).coerceAtLeast(MinPressScale)
                scale(scaleX = currentScale, scaleY = currentScale, pivot = center) {
                    this@draw.drawContent()
                }
            }
            PressFeedback.FlipInset -> {
                val currentScale = lerp(1f, FlipInsetPressedScale, progress).coerceAtLeast(MinPressScale)
                val dy = FlipInsetSinkDp.toPx() * progress
                translate(left = 0f, top = dy) {
                    scale(scaleX = currentScale, scaleY = currentScale, pivot = center) {
                        this@draw.drawContent()
                        val alpha = (FlipInsetScrimAlpha * progress).coerceIn(0f, 1f)
                        if (alpha > 0f) {
                            drawRect(Color.Black.copy(alpha = alpha))
                        }
                    }
                }
            }
            is PressFeedback.HardOffset -> {
                val tx = sanitizeOffsetPx(feedback.dx) * progress
                val ty = sanitizeOffsetPx(feedback.dy) * progress
                translate(left = tx, top = ty) {
                    this@draw.drawContent()
                }
            }
            PressFeedback.InvertFlash -> {
                drawContent()
                val alpha = progress.coerceIn(0f, 1f)
                if (alpha > 0f) {
                    drawRect(
                        color = Color.White.copy(alpha = alpha),
                        blendMode = BlendMode.Difference,
                    )
                }
            }
            PressFeedback.None -> {
                drawContent()
            }
        }
    }
}
