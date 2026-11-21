package com.mine.minechat.core.tools.webview

import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient

/** Releases an owned WebView on the main thread. */
fun releaseWebView(view: WebView) {
    view.webViewClient = WebViewClient()
    view.webChromeClient = null
    try {
        (view.parent as? ViewGroup)?.removeView(view)
        view.stopLoading()
    } finally {
        view.destroy()
    }
}
