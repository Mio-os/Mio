package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// 首次测量先占零高，下一帧起逐步交付高度。回屏恢复的块直接给自然尺寸。
@Composable
internal fun Modifier.streamEntry(
    active: Boolean,
    step: Dp = 6.dp,
    budget: StreamEntryBudget? = null,
): Modifier {
    if (!remember { active }) return this
    val shown = rememberSaveable { mutableStateOf(false) }
    if (!remember { !shown.value }) return this
    SideEffect { shown.value = true }
    return then(StreamEntryElement(step, budget))
}

// 同一气泡同时收到多个新块时，它们合用一份每帧高度预算。
internal class StreamEntryBudget {
    private var frame = Long.MIN_VALUE
    private var remaining = 0

    fun take(frameNanos: Long, step: Int, requested: Int): Int {
        if (frame != frameNanos) {
            frame = frameNanos
            remaining = step
        }
        return minOf(remaining, requested).also { remaining -= it }
    }
}

private data class StreamEntryElement(val step: Dp, val budget: StreamEntryBudget?) : ModifierNodeElement<StreamEntryNode>() {
    override fun create() = StreamEntryNode(step, budget)

    override fun update(node: StreamEntryNode) {
        node.step = step
        node.budget = budget
    }
}

private class StreamEntryNode(var step: Dp, var budget: StreamEntryBudget?) : Modifier.Node(), LayoutModifierNode {
    private var height = 0
    private var target = 0
    private var job: Job? = null
    private var entered = false

    override fun onReset() {
        job?.cancel()
        job = null
        height = 0
        target = 0
        entered = false
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val child = measurable.measure(constraints)
        if (isLookingAhead || entered) {
            return layout(child.width, child.height) { child.placeRelative(0, 0) }
        }
        target = child.height
        if (target > height && job?.isActive != true) {
            val stepPx = step.roundToPx().coerceAtLeast(1)
            job = coroutineScope.launch {
                do {
                    withFrameNanos { frame ->
                        val requested = (target - height).coerceIn(0, stepPx)
                        val granted = budget?.take(frame, stepPx, requested) ?: requested
                        if (granted > 0) {
                            height += granted
                            entered = height == target
                            invalidateMeasurement()
                        }
                    }
                } while (height < target)
            }
        }
        val visibleHeight = constraints.constrainHeight(height.coerceAtMost(target))
        return layout(child.width, visibleHeight) {
            if (visibleHeight > 0 && child.height > 0) {
                val fraction = visibleHeight.toFloat() / child.height
                // 整块原位长出，先不摆放零高子项，避免裁切出半行字。
                child.placeRelativeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    scaleY = fraction
                    alpha = fraction
                }
            }
        }
    }
}
