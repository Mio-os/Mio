package com.mine.mio.core.browser

import android.webkit.WebView
import java.net.URLEncoder

// 单标签页运行时状态，挂在 BrowserSession 的多标签池内，保持每页独立的 bridge、历史与加载状态。
internal class BrowserTabRuntime(
    val id: String,
    var view: WebView?,
    var bridge: BrowserBridge?,
    var url: String = "",
    var title: String = "",
    var loadProgress: Int = if (url.isBlank()) 100 else 0,
    var status: BrowserStatus = if (url.isBlank()) BrowserStatus.Ready else BrowserStatus.Loading,
    var desktopMode: Boolean = false,
    var snapshot: BrowserSnapshot? = null,
    var loadFailure: BrowserLoadFailure? = null,
    val invalidation: BrowserPageInvalidation = BrowserPageInvalidation(),
    val progress: BrowserNavigationProgress = BrowserNavigationProgress(),
) {
    fun canGoBack(): Boolean = view?.canGoBack() == true
    fun canGoForward(): Boolean = view?.canGoForward() == true

    fun toTabInfo(): BrowserTabInfo = BrowserTabInfo(
        id = id,
        url = url,
        title = title.ifBlank { snapshot?.title.orEmpty() },
        progress = loadProgress,
        status = status,
        canGoBack = canGoBack(),
        canGoForward = canGoForward(),
        desktopMode = desktopMode,
    )

    fun toPanelState(
        sessionId: String,
        tabs: List<BrowserTabInfo>,
        picking: Boolean,
        numbers: Boolean,
        manual: Boolean,
        selection: BrowserSelection?,
        revealSequence: Long = 0L,
    ): BrowserPanelState = BrowserPanelState(
        sessionId = sessionId,
        view = view,
        url = url,
        snapshot = snapshot,
        status = status,
        picking = picking,
        numbers = numbers,
        manual = manual,
        selection = selection,
        loadFailure = loadFailure,
        title = title.ifBlank { snapshot?.title.orEmpty() },
        progress = loadProgress,
        canGoBack = canGoBack(),
        canGoForward = canGoForward(),
        desktopMode = desktopMode,
        activeTabId = id,
        tabs = tabs,
        revealSequence = revealSequence,
    )

    fun applyPanelOverlay(panel: BrowserPanelState) {
        url = panel.url
        snapshot = panel.snapshot
        status = panel.status
        loadFailure = panel.loadFailure
    }
}

// 地址栏输入解析（纯 JVM 可测）：识别 http(s) URL、域名/localhost 直达，否则转标准网页搜索。
internal fun resolveAddressInput(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val lower = trimmed.lowercase()
    if (lower.startsWith("http://") || lower.startsWith("https://")) return trimmed
    val noSpace = !trimmed.any(Char::isWhitespace)
    val looksLikeHost = noSpace && (
        trimmed.contains('.') ||
            lower == "localhost" ||
            lower.startsWith("localhost:") ||
            lower.startsWith("localhost/")
        ) && !lower.contains("://")
    if (looksLikeHost) {
        val scheme = if (lower.startsWith("localhost") || lower.startsWith("127.") || lower.startsWith("192.168.") || lower.startsWith("10.")) {
            "http://"
        } else {
            "https://"
        }
        return scheme + trimmed
    }
    val encoded = URLEncoder.encode(trimmed, "UTF-8")
    return "https://www.google.com/search?q=$encoded"
}

// 剥离 Android WebView 默认 UA 中的 "; wv" 标记，避免普通站点因 WebView 标识降级或 403。
internal fun stripWebViewUa(ua: String): String =
    ua.replace("; wv)", ")").replace("; wv;", ";").replace("Version/4.0 ", "")

internal const val DESKTOP_CHROME_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
