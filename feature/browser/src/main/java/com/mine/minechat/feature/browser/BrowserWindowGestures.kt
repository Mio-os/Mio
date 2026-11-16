package com.mine.minechat.feature.browser

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput

/** Host-space deltas, with normal touch slop and no long-press timer. A drag cancels the sibling click. */
@Composable
internal fun Modifier.browserWindowDrag(
    window: BrowserWindowState,
    onStart: () -> Unit = {},
    onDrag: (Offset) -> Unit,
): Modifier {
    val currentStart by rememberUpdatedState(onStart)
    val currentDrag by rememberUpdatedState(onDrag)
    return pointerInput(window) {
        detectDragGestures(
            onDragStart = {
                window.manipulating = true
                currentStart()
            },
            onDragEnd = { window.manipulating = false },
            onDragCancel = { window.manipulating = false },
        ) { change, delta ->
            change.consume()
            currentDrag(delta)
        }
    }
}
