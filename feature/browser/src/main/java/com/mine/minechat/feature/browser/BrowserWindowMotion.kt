package com.mine.minechat.feature.browser

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue

/** Drag/resize follows the finger directly; button-driven changes animate only the display layer. */
@Composable
internal fun animatedBrowserPose(window: BrowserWindowState, area: BrowserWindowSize, keyboardVisible: Boolean): BrowserWindowPose {
    val target = window.geometry.displayed(area)
    val immediate = window.manipulating || keyboardVisible || window.geometry.mode == BrowserWindowMode.Minimized
    val motion = if (immediate) snap<Float>() else tween(180)
    val x by animateFloatAsState(target.x, motion, label = "Browser window x")
    val y by animateFloatAsState(target.y, motion, label = "Browser window y")
    val scale by animateFloatAsState(target.scale, motion, label = "Browser window scale")
    return window.geometry.fitPose(BrowserWindowPose(x, y, scale), area)
}
