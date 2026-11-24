package com.mine.mio.feature.browser

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue

// 拖动/缩放跟手零延迟；按钮切换全屏/小窗/比例带短促平滑动效。
@Composable
internal fun animatedBrowserBounds(
    window: BrowserWindowState,
    area: BrowserWindowSize,
    keyboardVisible: Boolean,
): BrowserWindowBounds {
    val target = window.geometry.displayed(area)
    val immediate = window.manipulating || keyboardVisible || window.geometry.mode == BrowserWindowMode.Minimized
    val motion = if (immediate) snap<Float>() else tween(180)
    val x by animateFloatAsState(target.x, motion, label = "Browser window x")
    val y by animateFloatAsState(target.y, motion, label = "Browser window y")
    val w by animateFloatAsState(target.width, motion, label = "Browser window w")
    val h by animateFloatAsState(target.height, motion, label = "Browser window h")
    return BrowserWindowBounds(x, y, w.coerceAtLeast(1f), h.coerceAtLeast(1f))
}
