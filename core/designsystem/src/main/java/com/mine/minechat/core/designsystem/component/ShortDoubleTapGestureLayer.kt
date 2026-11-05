package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration

// 双击判定窗口：200ms（区别于系统默认 300ms）
private const val DoubleTapTimeoutMillis = 200L

// 短双击（200ms）手势层：单击 / 双击 / 长按 + 长按拖动/抬手回调；覆盖 LocalViewConfiguration 注入 200ms 双击窗口。
// 使用红线：只在真有双击动作的地方用——onDoubleTap 非空时单击要等满双击窗口才回调，且本层无 indication
@Composable
fun ShortDoubleTapGestureLayer(
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    // 长按后抬手回调；null = 不需要。长按期间移出边界（系统取消）也会回调
    onLongPressEnd: (() -> Unit)? = null,
    // 长按期间手指位置回调（本层局部坐标）；null = 不需要。每次按住指针的移动都会上报
    onLongPressDrag: ((androidx.compose.ui.geometry.Offset) -> Unit)? = null,
    content: @Composable () -> Unit = {},
) {
    val base = LocalViewConfiguration.current
    val config = remember(base) {
        object : ViewConfiguration by base {
            override val doubleTapTimeoutMillis: Long get() = DoubleTapTimeoutMillis
        }
    }
    // 是否已进入长按态（由 ① 置位、由 ② 在抬起时消费并复位）
    val armed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    CompositionLocalProvider(LocalViewConfiguration provides config) {
        Box(
            modifier = modifier
                .pointerInput(onTap, onDoubleTap, onLongPress) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { onDoubleTap() },
                        onLongPress = {
                            armed.set(true)
                            onLongPress()
                        },
                    )
                }
                // ② 抬起/拖动监听：只有 armed 时才动作
                .then(
                    if (onLongPressEnd == null && onLongPressDrag == null) {
                        Modifier
                    } else {
                        Modifier.pointerInput(onLongPressEnd, onLongPressDrag) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (!armed.get()) continue
                                    // 按住期间上报每根按住指针的位置
                                    if (onLongPressDrag != null) {
                                        event.changes.filter { it.pressed }.forEach { onLongPressDrag(it.position) }
                                    }
                                    // 所有指针都抬起 = 松手（含移出边界被系统 cancel）
                                    if (onLongPressEnd != null) {
                                        val anyPressed = event.changes.any { it.pressed }
                                        if (!anyPressed) {
                                            // 先复位再回调：回调里可能同步重入
                                            armed.set(false)
                                            onLongPressEnd()
                                        }
                                    }
                                }
                            }
                        }
                    },
                ),
        ) {
            content()
        }
    }
}
