package com.mine.mio.core.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

private fun isWebAddress(uri: Uri) = uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null

internal fun androidNetworkFailure(url: String, code: Int, description: CharSequence?): BrowserLoadFailure {
    val reason = description?.toString()?.takeIf { it.isNotBlank() } ?: when (code) {
        WebViewClient.ERROR_HOST_LOOKUP -> "Host name lookup failed"
        WebViewClient.ERROR_CONNECT -> "Connection failed"
        WebViewClient.ERROR_IO -> "Network I/O error"
        WebViewClient.ERROR_TIMEOUT -> "Connection timed out"
        WebViewClient.ERROR_REDIRECT_LOOP -> "Too many redirects"
        WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "TLS handshake failed"
        else -> "WebView network error $code"
    }
    return BrowserLoadFailure.network(url, code, reason)
}

internal fun androidTlsFailure(url: String, code: Int): BrowserLoadFailure {
    val reason = when (code) {
        SslError.SSL_NOTYETVALID -> "Certificate is not yet valid"
        SslError.SSL_EXPIRED -> "Certificate has expired"
        SslError.SSL_IDMISMATCH -> "Certificate hostname mismatch"
        SslError.SSL_UNTRUSTED -> "Certificate authority is not trusted"
        SslError.SSL_DATE_INVALID -> "Certificate date is invalid"
        else -> "Invalid TLS certificate"
    }
    return BrowserLoadFailure.tls(url, code, reason)
}

internal interface BrowserNavigation {
    fun requested(view: WebView)
    fun started(view: WebView, url: String)
    fun committed(view: WebView, url: String)
    fun failed(view: WebView, failure: BrowserLoadFailure)
    fun finished(view: WebView, url: String)
    fun rendererGone(view: WebView)
    fun progress(view: WebView, progress: Int) {}
    fun title(view: WebView, title: String) {}
    fun favicon(view: WebView, icon: Bitmap?) {}
    fun createWindow(source: WebView, resultMsg: Message?): Boolean = false
    fun closeWindow(view: WebView) {}
}

internal fun applyBrowserUserAgent(settings: WebSettings, desktopMode: Boolean, defaultUa: String) {
    settings.userAgentString = if (desktopMode) DESKTOP_CHROME_UA else stripWebViewUa(defaultUa)
}

@SuppressLint("SetJavaScriptEnabled")
internal fun createBrowserView(
    activity: Activity,
    navigation: BrowserNavigation,
    desktopMode: Boolean = false,
): WebView = WebView(activity).apply {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        WebViewCompat.setProfile(this, "MioBrowser")
    }
    settings.apply {
        val defaultUa = userAgentString.orEmpty()
        applyBrowserUserAgent(this, desktopMode, defaultUa)
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        useWideViewPort = true
        loadWithOverviewMode = true
        builtInZoomControls = true
        displayZoomControls = false
        setSupportMultipleWindows(true)
        javaScriptCanOpenWindowsAutomatically = true
    }
    webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) = navigation.progress(view, newProgress)

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (!title.isNullOrBlank()) navigation.title(view, title)
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
            navigation.favicon(view, icon)
        }

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?,
        ): Boolean = navigation.createWindow(view, resultMsg)

        override fun onCloseWindow(window: WebView) = navigation.closeWindow(window)
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            if (!isWebAddress(request.url)) return true
            navigation.requested(view)
            return false
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            navigation.started(view, url)
            if (favicon != null) navigation.favicon(view, favicon)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = navigation.committed(view, url)

        override fun onPageFinished(view: WebView, url: String) = navigation.finished(view, url)

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) navigation.failed(
                view,
                androidNetworkFailure(request.url.toString(), error.errorCode, error.description),
            )
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) navigation.failed(
                view,
                BrowserLoadFailure.http(request.url.toString(), response.statusCode, response.reasonPhrase),
            )
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            navigation.failed(view, androidTlsFailure(error.url, error.primaryError))
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            navigation.rendererGone(view)
            return true
        }
    }
}
