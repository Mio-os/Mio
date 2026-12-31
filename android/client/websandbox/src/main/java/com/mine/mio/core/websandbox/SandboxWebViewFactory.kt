package com.mine.mio.core.websandbox

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.mine.mio.core.model.log.MineLog

// 沙箱专用独立 Profile：与内置浏览器 "MioBrowser" 物理隔离，绝不触碰或清理浏览器 Cookie 与登录态。
const val SANDBOX_WEBVIEW_PROFILE = "MioSandbox"

data class SandboxWebViewConfig(
    val profileName: String = SANDBOX_WEBVIEW_PROFILE,
    val supportZoom: Boolean = true,
    val domStorageEnabled: Boolean = true,
    val cacheMode: Int = WebSettings.LOAD_DEFAULT,
    val consoleLogTag: String = "SandboxConsole",
)

// 受控沙箱 WebView 统一工厂：独立 Profile + MATCH_PARENT 防 vh 塌 0 + JS 开 + file/content 四关 + 标准 HTTP 缓存 + 禁下载。
@SuppressLint("SetJavaScriptEnabled")
fun createSandboxWebView(
    appContext: Context,
    client: WebViewClientCompat,
    config: SandboxWebViewConfig = SandboxWebViewConfig(),
): WebView {
    val view = WebView(appContext)
    if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        WebViewCompat.setProfile(view, config.profileName)
    }
    // ⚠ wrap_content 布局模式下 Chromium 会把排版视口高强制置 0（vh/vmin 全塌 0），必须显式 MATCH_PARENT。
    view.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    assertNotWrapContentHeight(view, owner = "createSandboxWebView")
    view.settings.apply {
        javaScriptEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION")
        allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        allowUniversalAccessFromFileURLs = false
        cacheMode = config.cacheMode
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        mediaPlaybackRequiresUserGesture = false
        domStorageEnabled = config.domStorageEnabled
        setSupportZoom(config.supportZoom)
        builtInZoomControls = config.supportZoom
        displayZoomControls = false
    }
    view.webViewClient = client
    view.webChromeClient = sandboxConsoleClient(config.consoleLogTag)
    view.setDownloadListener(DownloadListener { _, _, _, _, _ -> })
    return view
}

// 主线程安全释放沙箱 WebView：先脱父、停载再 destroy；绝不清理任何全局或 Browser Cookie。
fun releaseSandboxWebView(view: WebView) {
    view.webViewClient = WebViewClient()
    view.webChromeClient = null
    try {
        (view.parent as? ViewGroup)?.removeView(view)
        view.stopLoading()
    } finally {
        runCatching { view.destroy() }
    }
}

private fun sandboxConsoleClient(tag: String): WebChromeClient = object : WebChromeClient() {
    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
        val level = message.messageLevel()
        if (level == ConsoleMessage.MessageLevel.ERROR || level == ConsoleMessage.MessageLevel.WARNING) {
            MineLog.w(
                tag,
                "${level.toString().lowercase()} @${message.sourceId()}:${message.lineNumber()} ${message.message()}",
            )
        }
        return true
    }
}
