package com.mine.mio.feature.browser

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue

// 拖动/缩放跟手零延迟；按钮切换全屏/小窗/比例带短促平滑动效；键盘避让智能保原地。
@Composable
internal fun animatedBrowserPlacement(
    window: BrowserWindowState,
    full: BrowserWindowSize,
    keyboardPx: Float,
    safeTop: Float,
): BrowserWindowPlacementState {
    val target = window.geometry.displayedForKeyboard(full, keyboardPx, safeTop)
    val immediate = window.manipulating || keyboardPx > 0f || window.geometry.mode == BrowserWindowMode.Minimized
    val motion = if (immediate) snap<Float>() else tween(180)
    val x by animateFloatAsState(target.x, motion, label = "Browser window x")
    val y by animateFloatAsState(target.y, motion, label = "Browser window y")
    val scale by animateFloatAsState(target.scale, motion, label = "Browser window scale")
    return BrowserWindowPlacementState(x, y, target.viewport, scale.coerceAtLeast(.05f))
}
