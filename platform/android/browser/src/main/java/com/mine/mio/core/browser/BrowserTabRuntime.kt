package com.mine.mio.core.browser

import android.graphics.Bitmap
import android.webkit.WebView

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
    var favicon: Bitmap? = null,
    var thumbnail: Bitmap? = null,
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

    fun toPreview(): BrowserTabPreview = BrowserTabPreview(favicon = favicon, thumbnail = thumbnail)

    fun toPanelState(
        sessionId: String,
        tabs: List<BrowserTabInfo>,
        picking: Boolean,
        numbers: Boolean,
        manual: Boolean,
        selection: BrowserSelection?,
        revealSequence: Long = 0L,
        tabPreviews: Map<String, BrowserTabPreview> = emptyMap(),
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
        tabPreviews = tabPreviews,
    )

    fun applyPanelOverlay(panel: BrowserPanelState) {
        url = panel.url
        snapshot = panel.snapshot
        status = panel.status
        loadFailure = panel.loadFailure
    }
}
