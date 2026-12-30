package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.mioSpring

// 人因甜区（三态共存：单击 / 双击 / 长按说话）：
// 专用 awaitEachGesture 状态机——取消 detectTapGestures 的 40ms 双击最小间隔盲区，
// 第二下落下即触发双击（避免第二下微滑被判取消并回退成单击），窗口 0~270ms、长按 320ms。
internal const val DoubleTapTimeoutMillis = 270L
internal const val LongPressTimeoutMillis = 320L
private const val FirstPressSlopMultiplier = 1.5f

private enum class FirstPressOutcome { Released, Cancelled, LongPressed }

// 单击需等待双击窗口且本层无涟漪，只给确实需要三态的控件使用；按下即给轻微缩放反馈消除等待期迟钝感。
@Composable
fun ShortDoubleTapGestureLayer(
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    onLongPressEnd: (() -> Unit)? = null,
    content: @Composable () -> Unit = {},
) {
    // 输入栏重组时更新回调，保留正在进行的手势。
    val tap = rememberUpdatedState(onTap)
    val doubleTap = rememberUpdatedState(onDoubleTap)
    val longPress = rememberUpdatedState(onLongPress)
    val longPressEnd = rememberUpdatedState(onLongPressEnd)
    var pressed by remember { mutableStateOf(false) }
    val reducedMotion = LocalReducedMotion.current
    val feedback = LocalMioStyleKit.current.tokens.motion.pressFeedback
    val targetScale = if (pressed && !reducedMotion && feedback is PressFeedback.Scale) {
        feedback.factor
    } else {
        1f
    }
    val pressScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = mioSpring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "pillPressScale",
    )

    Box(
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = true)
                firstDown.consume()
                val slop = viewConfiguration.touchSlop * FirstPressSlopMultiplier
                var longPressed = false
                pressed = true
                try {
                    val outcome = awaitFirstPress(firstDown.id, firstDown.position, slop)
                    when (outcome) {
                        FirstPressOutcome.Cancelled -> return@awaitEachGesture
                        FirstPressOutcome.LongPressed -> {
                            longPressed = true
                            longPress.value()
                            awaitPointerRelease(firstDown.id)
                            return@awaitEachGesture
                        }
                        FirstPressOutcome.Released -> {
                            pressed = false
                        }
                    }
                    // 0ms 起即接收第二下（无 40ms 盲区），落下瞬间确认双击，不再等待抬手。
                    val secondDown = withTimeoutOrNull(DoubleTapTimeoutMillis) {
                        awaitFirstDown(requireUnconsumed = true)
                    }
                    if (secondDown == null) {
                        tap.value()
                        return@awaitEachGesture
                    }
                    secondDown.consume()
                    pressed = true
                    doubleTap.value()
                    awaitPointerRelease(secondDown.id)
                } finally {
                    pressed = false
                    if (longPressed) {
                        longPressEnd.value?.invoke()
                    }
                }
            }
        },
    ) {
        // 缩放只施加在内层，避免污染外层节点上报的锚点矩形（如 HomeZoom / 附件菜单 pillRect）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                },
        ) {
            content()
        }
    }
}

private suspend fun AwaitPointerEventScope.awaitFirstPress(
    pointerId: PointerId,
    downPosition: androidx.compose.ui.geometry.Offset,
    slop: Float,
): FirstPressOutcome = try {
    var result: FirstPressOutcome? = null
    withTimeout(LongPressTimeoutMillis) {
        while (result == null) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.firstOrNull { it.id == pointerId }
            when {
                change == null || change.isConsumed -> result = FirstPressOutcome.Cancelled
                !change.pressed -> {
                    change.consume()
                    result = FirstPressOutcome.Released
                }
                (change.position - downPosition).getDistance() > slop -> {
                    result = FirstPressOutcome.Cancelled
                }
            }
        }
    }
    result ?: FirstPressOutcome.Cancelled
} catch (_: PointerEventTimeoutCancellationException) {
    FirstPressOutcome.LongPressed
}

private suspend fun AwaitPointerEventScope.awaitPointerRelease(pointerId: PointerId) {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val tracked = event.changes.firstOrNull { it.id == pointerId }
        if (tracked == null || !tracked.pressed) {
            tracked?.consume()
            return
        }
        if (event.changes.all { !it.pressed }) return
    }
}
