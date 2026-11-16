package com.mine.minechat.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

/** Unscaled gesture surfaces: deltas stay in host pixels while the live page is transformed. */
@Composable
internal fun BrowserWindowHandles(
    window: BrowserWindowState,
    area: BrowserWindowSize,
    bounds: BrowserWindowBounds,
    scale: Float,
) {
    val density = LocalDensity.current
    val currentArea by rememberUpdatedState(area)
    val haptic = LocalHapticFeedback.current
    val minimumWidth = with(density) { BrowserWindowDimens.minimumWidth.toPx() }
    val gripWidth = with(density) { BrowserWindowDimens.gripWidth.toPx() }.coerceAtMost(bounds.width / 2f)
    val gripHeight = with(density) { BrowserWindowDimens.header.toPx() } * scale
    val gripLabel = stringResource(R.string.browser_window_handle)
    Box(Modifier
        .offset { IntOffset((bounds.x + (bounds.width - gripWidth) / 2f).roundToInt(), bounds.y.roundToInt()) }
        .width(with(density) { gripWidth.toDp() }).height(with(density) { gripHeight.toDp() })
        .semantics { contentDescription = gripLabel }
        .pointerInput(window) {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    window.manipulating = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    window.geometry = window.geometry.beginMove(currentArea)
                },
                onDragEnd = { window.manipulating = false },
                onDragCancel = { window.manipulating = false },
            ) { change, delta ->
                change.consume()
                window.geometry = window.geometry.move(delta.x, delta.y, currentArea)
            }
        }.clickable(role = Role.Button, onClick = window::toggleTools))
    BrowserResizeHandle(window, currentArea, bounds, scale, minimumWidth)
}

@Composable
private fun BrowserResizeHandle(
    window: BrowserWindowState, area: BrowserWindowSize, bounds: BrowserWindowBounds,
    scale: Float, minimumWidth: Float,
) {
    val density = LocalDensity.current
    val currentArea by rememberUpdatedState(area)
    val height = with(density) { BrowserWindowDimens.footer.toPx() } * scale
    val width = with(density) { BrowserTouchTarget.toPx() }
    val label = stringResource(R.string.browser_window_resize)
    Box(Modifier
        .offset { IntOffset((bounds.x + bounds.width - width).roundToInt(), (bounds.y + bounds.height - height).roundToInt()) }
        .width(BrowserTouchTarget).height(with(density) { height.toDp() })
        .semantics { contentDescription = label }
        .pointerInput(window) {
            detectDragGestures(
                onDragStart = { window.manipulating = true },
                onDragEnd = { window.manipulating = false },
                onDragCancel = { window.manipulating = false },
            ) { change, delta ->
                change.consume()
                window.geometry = window.geometry.resize(delta.x, delta.y, currentArea, minimumWidth)
            }
        })
}
