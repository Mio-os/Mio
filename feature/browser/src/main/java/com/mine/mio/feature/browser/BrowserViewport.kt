package com.mine.mio.feature.browser

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

// 真实窗口尺寸承载 WebView：直接按窗口实际宽高排布（文字清晰、原生触摸零逆矩阵偏差）。
@Composable
internal fun BrowserViewport(view: WebView?, interactive: Boolean, modifier: Modifier = Modifier) {
    if (view == null) return
    key(view) {
        AndroidView(
            factory = { ctx ->
                (view.parent as? ViewGroup)?.removeView(view)
                FrameLayout(ctx).apply {
                    addView(
                        view,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }
            },
            modifier = modifier.fillMaxSize(),
            update = { host ->
                host.visibility = if (interactive) View.VISIBLE else View.INVISIBLE
                host.alpha = if (interactive) 1f else 0f
                host.importantForAccessibility = if (interactive) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                if (!interactive && view.hasFocus()) view.clearFocus()
                view.isFocusableInTouchMode = interactive
                view.isFocusable = interactive
            },
            onRelease = { host -> host.removeView(view) },
        )
    }
}
