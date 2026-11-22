package com.mine.minechat.core.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.mine.minechat.core.tools.local.webgrab.WebGrabUrl

internal fun browserUrl(raw: String): String? = WebGrabUrl.normalize(raw)?.takeIf { isWebAddress(Uri.parse(it)) }

private fun isWebAddress(uri: Uri) = uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null

internal interface BrowserNavigation {
    fun requested(view: WebView)
    fun started(view: WebView, url: String)
    fun committed(view: WebView, url: String)
    fun failed(view: WebView, failure: BrowserLoadFailure)
    fun finished(view: WebView, url: String)
    fun rendererGone(view: WebView)
}

@SuppressLint("SetJavaScriptEnabled")
internal fun createBrowserView(activity: Activity, navigation: BrowserNavigation): WebView = WebView(activity).apply {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        WebViewCompat.setProfile(this, "MineChatBrowser")
    }
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        useWideViewPort = true
        loadWithOverviewMode = true
        builtInZoomControls = true
        displayZoomControls = false
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            if (!isWebAddress(request.url)) return true
            navigation.requested(view)
            return false
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = navigation.started(view, url)

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = navigation.committed(view, url)

        override fun onPageFinished(view: WebView, url: String) = navigation.finished(view, url)

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) navigation.failed(view,
                BrowserLoadFailure.network(request.url.toString(), error.errorCode, error.description))
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) navigation.failed(view,
                BrowserLoadFailure.http(request.url.toString(), response.statusCode, response.reasonPhrase))
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            // The SSL callback has no isForMainFrame. Confirm its URL on the top-level navigation before reporting.
            navigation.failed(view, BrowserLoadFailure.tls(error.url, error.primaryError))
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            navigation.rendererGone(view)
            return true
        }
    }
}

/** Pause WebView rendering when backgrounded or minimized without an active Agent tool/page load. */
internal class BrowserPauseGate<V : Any>(
    private val pause: (V) -> Unit,
    private val resume: (V) -> Unit,
) {
    private var target: V? = null
    private var paused = false
    private var foreground = false
    private var panelVisible = true
    private var toolInFlight = 0
    private var loading = false

    val isPaused: Boolean get() = paused

    fun attach(view: V) {
        target = view
        paused = false
        sync()
    }

    fun detach() {
        target = null
        paused = false
        loading = false
    }

    fun setForeground(visible: Boolean) {
        foreground = visible
        sync()
    }

    fun setPanelVisible(visible: Boolean) {
        panelVisible = visible
        sync()
    }

    fun setLoading(active: Boolean) {
        loading = active
        sync()
    }

    fun beginTool() {
        toolInFlight++
        sync()
    }

    fun endTool() {
        if (toolInFlight > 0) toolInFlight--
        sync()
    }

    private fun sync() {
        val view = target ?: return
        val wantPaused = !foreground || (!panelVisible && toolInFlight == 0 && !loading)
        if (wantPaused && !paused) {
            paused = true
            pause(view)
        } else if (!wantPaused && paused) {
            paused = false
            resume(view)
        }
    }
}
