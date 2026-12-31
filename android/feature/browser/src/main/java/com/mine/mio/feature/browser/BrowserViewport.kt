package com.mine.mio.feature.browser

import android.view.View
import android.webkit.WebView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.viewinterop.AndroidView

// 固定逻辑视口承载 WebView：外层等比缩放时通过 BrowserTouchHost 逆矩阵修正触摸坐标，支持多指缩放与滚动。
@Composable
internal fun BrowserViewport(view: WebView?, interactive: Boolean, modifier: Modifier = Modifier) {
    if (view == null) return
    key(view) {
        val host = remember(view) { BrowserTouchHost(view.context, view) }
        AndroidView(
            factory = { host },
            modifier = modifier.fillMaxSize().onGloballyPositioned { coordinates ->
                val origin = coordinates.localToRoot(Offset.Zero)
                val x = coordinates.localToRoot(Offset(1f, 0f)) - origin
                val y = coordinates.localToRoot(Offset(0f, 1f)) - origin
                host.updateTransform(BrowserInputTransform(x.x, y.x, x.y, y.y))
            },
            update = {
                it.visibility = if (interactive) View.VISIBLE else View.INVISIBLE
                it.alpha = if (interactive) 1f else 0f
                it.importantForAccessibility = if (interactive) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                if (!interactive && view.hasFocus()) view.clearFocus()
                view.isFocusableInTouchMode = interactive
                view.isFocusable = interactive
                it.setOnTouchListener(if (interactive) null else ignoreTouch)
            },
            onRelease = { it.removeView(view) },
        )
    }
}

private val ignoreTouch = View.OnTouchListener { _, _ -> true }
