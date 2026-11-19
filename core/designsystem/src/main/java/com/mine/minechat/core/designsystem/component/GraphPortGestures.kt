package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.IntSize

@Composable
fun <P : Any> Modifier.graphPortGestures(
    isOutput: (P) -> Boolean,
    hitPort: (Offset, IntSize) -> P?,
    onTap: (P) -> Unit,
    onDrag: (P, Offset, IntSize) -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
): Modifier {
    val hit by rememberUpdatedState(hitPort)
    val output by rememberUpdatedState(isOutput)
    val tap by rememberUpdatedState(onTap)
    val drag by rememberUpdatedState(onDrag)
    val release by rememberUpdatedState(onRelease)
    val cancel by rememberUpdatedState(onCancel)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed) return@awaitEachGesture
            val port = hit(down.position, size) ?: return@awaitEachGesture
            down.consume()
            var dragged = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.any { it.id != down.id && it.pressed }) break
                    val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (pointer.isConsumed) break
                    pointer.consume()
                    val overSlop = (pointer.position - down.position).getDistance() >= viewConfiguration.touchSlop
                    if (!pointer.pressed) {
                        if (dragged) {
                            drag(port, pointer.position, size)
                            release()
                            dragged = false
                        } else if (!overSlop) {
                            tap(port)
                        }
                        break
                    }
                    if (output(port) && (dragged || overSlop)) {
                        dragged = true
                        drag(port, pointer.position, size)
                    }
                }
            } finally {
                if (dragged) cancel()
            }
        }
    }
}
