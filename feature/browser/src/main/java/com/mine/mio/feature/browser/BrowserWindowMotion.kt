package com.mine.mio.feature.browser

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue

// 拖动/缩放跟手零延迟；按钮切换全屏/小窗/比例带短促平滑动效。
@Composable
internal fun animatedBrowserPlacement(
    window: BrowserWindowState,
    area: BrowserWindowSize,
    chromeHeight: Float,
    keyboardVisible: Boolean,
): BrowserWindowPlacementState {
    val target = window.geometry.displayed(area, chromeHeight)
    val immediate = window.manipulating || keyboardVisible || window.geometry.mode == BrowserWindowMode.Minimized
    val motion = if (immediate) snap<Float>() else tween(180)
    val x by animateFloatAsState(target.x, motion, label = "Browser window x")
    val y by animateFloatAsState(target.y, motion, label = "Browser window y")
    val scale by animateFloatAsState(target.scale, motion, label = "Browser window scale")
    return BrowserWindowPlacementState(x, y, target.viewport, scale.coerceAtLeast(.05f))
}
