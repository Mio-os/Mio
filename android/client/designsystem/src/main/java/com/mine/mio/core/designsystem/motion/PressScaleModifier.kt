package com.mine.mio.core.designsystem.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.MotionScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.util.lerp
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import kotlinx.coroutines.CoroutineStart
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
private const val FlipInsetScrimAlpha = 0.06f
private const val InvertColorOffset = 255f
private val FlipInsetSinkDp = 1.dp

/**
 * 开放式按压反馈原语：按当前 `LocalMioStyleKit.current.tokens.motion.pressFeedback` 与 `LocalReducedMotion.current`
 * 分发 5 种按压协议（Scale / FlipInset / HardOffset / InvertFlash / None），零重组、零布局重测，
 * 且在 `onReset` / `onAttach` 时同步复位，绝不卡死或首帧闪烁。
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
    private val layerPaint = Paint()
    private val colorMatrixValues = FloatArray(20)
    private var collectJob: Job? = null
    private var animJob: Job? = null
    private val activePresses = HashSet<PressInteraction.Press>()
    private var lastTarget: Float = 0f

    override fun onAttach() {
        resetProgressImmediately()
        startCollecting()
    }

    override fun onReset() {
        super.onReset()
        resetProgressImmediately()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        animJob?.cancel()
        animJob = null
        activePresses.clear()
        lastTarget = 0f
    }

    private fun resetProgressImmediately() {
        activePresses.clear()
        lastTarget = 0f
        animJob?.cancel()
        animJob = null
        if (progressAnim.value != 0f && isAttached) {
            animJob = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                progressAnim.snapTo(0f)
            }
        }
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
            animateToTarget(0f, forceReevaluate = true)
        } else if (
            enabledChanged ||
            (feedbackChanged && (activePresses.isNotEmpty() || progressAnim.value > 0f))
        ) {
            animateToTarget(currentTargetProgress(), forceReevaluate = feedbackChanged)
        }
        if (feedbackChanged) {
            invalidateDraw()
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

    private fun animateToTarget(rawTarget: Float, forceReevaluate: Boolean = false) {
        val reducedMotion = currentValueOf(LocalReducedMotion)
        val motion = currentValueOf(LocalMioStyleKit).tokens.motion
        val feedback = feedbackOverride ?: motion.pressFeedback
        val target = if (reducedMotion || feedback is PressFeedback.None) 0f else rawTarget
        if (!forceReevaluate && target == lastTarget && (progressAnim.value == target || animJob?.isActive == true)) {
            return
        }
        lastTarget = target
        animJob?.cancel()
        val instant = reducedMotion ||
            durationMs == 0 ||
            motion.paradigm == MotionParadigm.Instant ||
            feedback is PressFeedback.HardOffset ||
            feedback is PressFeedback.InvertFlash ||
            feedback is PressFeedback.None
        animJob = coroutineScope.launch(
            start = if (instant) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT,
        ) {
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

    // 保留 Alpha 通道的离屏滤色层：严格贴合圆角/胶囊/矢量图标自身透明度边缘，严禁向包围盒透明角外溢。
    private fun ContentDrawScope.drawWithAlphaPreservingColorMatrix(
        rgbScale: Float,
        rgbOffset: Float,
    ) {
        colorMatrixValues[0] = rgbScale
        colorMatrixValues[4] = rgbOffset
        colorMatrixValues[6] = rgbScale
        colorMatrixValues[9] = rgbOffset
        colorMatrixValues[12] = rgbScale
        colorMatrixValues[14] = rgbOffset
        colorMatrixValues[18] = 1f
        layerPaint.colorFilter = ColorFilter.colorMatrix(ColorMatrix(colorMatrixValues))
        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(Offset.Zero, size), layerPaint)
            try {
                this@drawWithAlphaPreservingColorMatrix.drawContent()
            } finally {
                canvas.restore()
            }
        }
    }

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
                val p = progress.coerceIn(0f, 1f)
                val rgbScale = lerp(1f, 1f - FlipInsetScrimAlpha, p)
                translate(left = 0f, top = dy) {
                    scale(scaleX = currentScale, scaleY = currentScale, pivot = center) {
                        this@draw.drawWithAlphaPreservingColorMatrix(rgbScale = rgbScale, rgbOffset = 0f)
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
                val p = progress.coerceIn(0f, 1f)
                if (p > 0f) {
                    drawWithAlphaPreservingColorMatrix(
                        rgbScale = lerp(1f, -1f, p),
                        rgbOffset = lerp(0f, InvertColorOffset, p),
                    )
                } else {
                    drawContent()
                }
            }
            PressFeedback.None -> {
                drawContent()
            }
        }
    }
}
