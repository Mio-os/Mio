package com.mine.mio.feature.browser

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

// 胶囊等静态增量拖动。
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

// 根坐标锚定拖放（对齐 TestAPK getRawX/Y）：按下瞬间锁死初始几何快照与根坐标系按下点，
// 每帧用「当前根坐标 - 按下根坐标」一次性算目标位姿，彻底消除控件随窗口移动引发的增量反馈漂移，1:1 绝对跟手。
@Composable
internal fun Modifier.browserRootDrag(
    window: BrowserWindowState,
    key: Any = Unit,
    onStart: () -> BrowserWindowGeometry = { window.geometry },
    onDrag: (anchor: BrowserWindowGeometry, totalDelta: Offset) -> Unit,
    onEnd: () -> Unit = {},
): Modifier {
    val currentStart by rememberUpdatedState(onStart)
    val currentDrag by rememberUpdatedState(onDrag)
    val currentEnd by rememberUpdatedState(onEnd)
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onGloballyPositioned { coords = it }.pointerInput(window, key) {
        var startRoot = Offset.Zero
        var anchor: BrowserWindowGeometry? = null
        detectDragGestures(
            onDragStart = { local ->
                window.manipulating = true
                startRoot = coords?.takeIf { it.isAttached }?.localToRoot(local) ?: local
                anchor = currentStart()
            },
            onDragEnd = {
                anchor = null
                currentEnd()
                window.manipulating = false
            },
            onDragCancel = {
                anchor = null
                currentEnd()
                window.manipulating = false
            },
        ) { change, _ ->
            change.consume()
            val base = anchor ?: return@detectDragGestures
            val nowRoot = coords?.takeIf { it.isAttached }?.localToRoot(change.position) ?: change.position
            currentDrag(base, nowRoot - startRoot)
        }
    }
}
