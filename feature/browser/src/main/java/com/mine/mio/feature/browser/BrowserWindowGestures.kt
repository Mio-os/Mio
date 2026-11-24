package com.mine.mio.feature.browser

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

// 顶部裸三点单通道手势：位移超过 touchSlop 立刻进入 1:1 根坐标拖窗并取消长按（绝不弹菜单）；
// 保持静止不移动并达到系统长按时长才触发菜单，短按松手无动作防误触。
@Composable
internal fun Modifier.browserTopHandleGesture(
    window: BrowserWindowState,
    menuAllowed: Boolean,
    onDragStart: () -> BrowserWindowGeometry,
    onDrag: (anchor: BrowserWindowGeometry, totalDelta: Offset) -> Unit,
    onDragStateChange: (Boolean) -> Unit,
    onHoldProgress: (Float) -> Unit,
    onLongPress: () -> Unit,
): Modifier {
    val currentAllowed by rememberUpdatedState(menuAllowed)
    val currentDragStart by rememberUpdatedState(onDragStart)
    val currentDrag by rememberUpdatedState(onDrag)
    val currentDragState by rememberUpdatedState(onDragStateChange)
    val currentHold by rememberUpdatedState(onHoldProgress)
    val currentLongPress by rememberUpdatedState(onLongPress)
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onGloballyPositioned { coords = it }.pointerInput(window) {
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                val downLocal = down.position
                val startRoot = coords?.takeIf { it.isAttached }?.localToRoot(downLocal) ?: downLocal
                val slop = viewConfiguration.touchSlop
                val timeoutMs = viewConfiguration.longPressTimeoutMillis.coerceAtLeast(200L)
                var dragging = false
                var triggered = false
                var anchor: BrowserWindowGeometry? = null
                val holdJob = if (currentAllowed) {
                    launch {
                        val graceMs = 60L
                        delay(graceMs)
                        val startNs = System.nanoTime()
                        val rampMs = (timeoutMs - graceMs).coerceAtLeast(1L)
                        while (true) {
                            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                            val p = (elapsedMs.toFloat() / rampMs).coerceIn(0f, 1f)
                            currentHold(p)
                            if (elapsedMs >= rampMs) break
                            delay(16L)
                        }
                        if (!dragging) {
                            triggered = true
                            currentHold(0f)
                            currentLongPress()
                        }
                    }
                } else null
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (triggered) {
                            change.consume()
                            continue
                        }
                        val nowRoot = coords?.takeIf { it.isAttached }?.localToRoot(change.position) ?: change.position
                        val totalRoot = nowRoot - startRoot
                        if (!dragging) {
                            val moved = maxOf((change.position - downLocal).getDistance(), totalRoot.getDistance())
                            if (moved > slop) {
                                holdJob?.cancel()
                                currentHold(0f)
                                dragging = true
                                window.manipulating = true
                                currentDragState(true)
                                anchor = currentDragStart()
                                change.consume()
                                anchor?.let { currentDrag(it, totalRoot) }
                            }
                        } else {
                            change.consume()
                            anchor?.let { currentDrag(it, totalRoot) }
                        }
                    }
                } finally {
                    holdJob?.cancel()
                    currentHold(0f)
                    if (dragging) {
                        window.manipulating = false
                        currentDragState(false)
                    }
                }
            }
        }
    }
}

// 透明边缘缩放覆盖层（非缩放屏像素，跨卡片底缘 8dp + 卡片外沿下方 10dp），全走根坐标 1:1 跟手。
@Composable
internal fun BottomResizeOverlay(
    window: BrowserWindowState,
    onResizeBottom: (BrowserWindowGeometry, Float) -> Unit,
    onResizeCorner: (BrowserWindowGeometry, Float, Float, Boolean) -> Unit,
    onResizeEnd: () -> Unit,
) {
    val desc = stringResource(R.string.browser_window_resize)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(BrowserWindowDimens.resizeStripHeight)
            .semantics { contentDescription = desc },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(BrowserWindowDimens.cornerResizeWidth)
                .fillMaxHeight()
                .browserRootDrag(
                    window = window,
                    key = "bl",
                    onDrag = { anchor, total -> onResizeCorner(anchor, total.x, total.y, true) },
                    onEnd = onResizeEnd,
                ),
        )
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .browserRootDrag(
                    window = window,
                    key = "b",
                    onDrag = { anchor, total -> onResizeBottom(anchor, total.y) },
                    onEnd = onResizeEnd,
                ),
        )
        Box(
            Modifier
                .width(BrowserWindowDimens.cornerResizeWidth)
                .fillMaxHeight()
                .browserRootDrag(
                    window = window,
                    key = "br",
                    onDrag = { anchor, total -> onResizeCorner(anchor, total.x, total.y, false) },
                    onEnd = onResizeEnd,
                ),
        )
    }
}
