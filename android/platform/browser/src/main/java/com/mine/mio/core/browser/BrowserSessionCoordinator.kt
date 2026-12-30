package com.mine.mio.core.browser

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Message
import android.util.Log
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebViewFeature
import com.mine.mio.core.tools.webview.releaseWebView
import kotlinx.coroutines.flow.MutableStateFlow

// 多标签页生命周期与用户控制协调器：承载标签池、暂停门、桥挂载与 WebView 导航回调（自 BrowserSession 拆出守 300 行硬门）。
internal class BrowserSessionCoordinator(
    private val mutableState: MutableStateFlow<BrowserPanelState?>,
) {
    var ownerSessionId: String? = null
    val tabs = mutableListOf<BrowserTabRuntime>()
    var activeTabId: String? = null
    private var nextTabSeq = 0
    var activity: Activity? = null
    var foreground = false
    var picking = false
    var numbers = false
    var manual = false
    var userOpened = false
    var selection: BrowserSelection? = null
    var overlayTheme: BrowserOverlayTheme? = null
    private var selectionSequence = 0L
    var revealSequence = 0L
    val pauseGate = BrowserPauseGate<WebView>(WebView::onPause, WebView::onResume)

    fun activeTab(): BrowserTabRuntime? = tabs.firstOrNull { it.id == activeTabId } ?: tabs.lastOrNull()
    fun tabFor(view: WebView): BrowserTabRuntime? = tabs.firstOrNull { it.view === view }

    fun release() {
        pauseGate.detach()
        tabs.forEach { tab ->
            tab.bridge?.close()
            tab.view?.let(::releaseWebView)
        }
        tabs.clear()
        activeTabId = null
        ownerSessionId = null
        picking = false; numbers = false; manual = false; userOpened = false; selection = null
        mutableState.value = null
    }

    fun createTab(owner: Activity, url: String, desktopMode: Boolean = false): BrowserTabRuntime {
        while (tabs.size >= MAX_TABS) {
            val victim = tabs.firstOrNull { it.id != activeTabId } ?: tabs.first()
            tabs.remove(victim)
            victim.bridge?.close()
            victim.view?.let(::releaseWebView)
        }
        val view = createBrowserView(owner, navigation, desktopMode)
        val tab = BrowserTabRuntime(
            id = "tab-${++nextTabSeq}",
            view = view,
            bridge = null,
            url = url,
            desktopMode = desktopMode,
        )
        tab.bridge = attachBridge(tab, view)
        tabs += tab
        return tab
    }

    fun attachBridge(tab: BrowserTabRuntime, view: WebView): BrowserBridge? {
        val bridge = BrowserBridge(
            onSnapshot = { snap -> onTabSnapshot(tab, snap) },
            onPicked = { doc, id -> pick(tab, doc, id) },
            canDispatchFrameAction = { foreground && activeTab() === tab && tab.view === view && tab.status == BrowserStatus.Working && !picking && !manual },
        )
        return runCatching {
            selectAndInstallBridge(
                isolatedSupported = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD),
                installIsolated = { bridge.installIsolated(view) },
                installCompat = { bridge.installCompat(view) },
            )
            bridge
        }.getOrNull()
    }

    fun activateTab(tab: BrowserTabRuntime) {
        val previous = activeTab()
        if (previous != null && previous !== tab) {
            captureThumbnailFor(previous)
            previous.view?.onPause()
        }
        activeTabId = tab.id
        picking = false; selection = null
        tab.view?.let { view ->
            pauseGate.setLoading(tab.status == BrowserStatus.Loading)
            pauseGate.attach(view)
            if (foreground) view.onResume()
        }
        publishState(pushDisplay = true)
    }

    fun captureActiveTabThumbnail() {
        val active = activeTab() ?: return
        if (captureThumbnailFor(active)) publishState()
    }

    private fun captureThumbnailFor(tab: BrowserTabRuntime): Boolean {
        val view = tab.view ?: return false
        if (tab.url.isBlank()) {
            tab.thumbnail = null
            return false
        }
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return false
        return try {
            val scale = (TAB_THUMB_MAX_EDGE.toFloat() / maxOf(w, h)).coerceAtMost(1f)
            val outW = (w * scale).toInt().coerceAtLeast(1)
            val outH = (h * scale).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.RGB_565)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE) // optical-color: headless RGB_565 thumbnail bitmap opaque backdrop
            canvas.scale(scale, scale)
            canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
            view.draw(canvas)
            tab.thumbnail = bmp
            true
        } catch (err: Throwable) {
            Log.d(TAG, "captureThumbnailFor skipped: ${err.message}")
            false
        }
    }

    fun invalidateTab(tab: BrowserTabRuntime, url: String, navigation: Boolean) {
        if (navigation) tab.bridge?.onNavigationRequested()
        val current = tab.toPanelState(ownerSessionId.orEmpty(), emptyList(), picking, numbers, manual, selection)
        val updated = tab.invalidation.invalidate(current, url, navigation)
        tab.applyPanelOverlay(updated)
        if (activeTab() === tab) {
            picking = false; selection = null
            pauseGate.setLoading(tab.status == BrowserStatus.Loading)
            publishState()
        }
    }

    fun onTabSnapshot(tab: BrowserTabRuntime, snapshot: BrowserSnapshot) {
        if (tab.loadFailure != null || !tab.invalidation.accepts(snapshot)) return
        val changedPage = tab.snapshot?.documentId != snapshot.documentId
        tab.url = snapshot.url
        if (snapshot.title.isNotBlank()) tab.title = snapshot.title
        tab.snapshot = snapshot
        if (tab.status == BrowserStatus.Loading) tab.status = if (manual) BrowserStatus.Manual else BrowserStatus.Ready
        if (activeTab() === tab) {
            if (changedPage) { picking = false; selection = null }
            pauseGate.setLoading(tab.status == BrowserStatus.Loading)
            publishState(pushDisplay = changedPage)
        } else {
            publishState()
        }
    }

    fun pick(tab: BrowserTabRuntime, documentId: String, id: Int) {
        if (activeTab() !== tab) return
        val snapshot = tab.snapshot?.takeIf { it.documentId == documentId } ?: return
        if (snapshot.elements.none { it.id == id }) return
        picking = false
        selection = BrowserSelection(snapshot.reference(id), ++selectionSequence)
        publishState()
    }

    fun markTab(tab: BrowserTabRuntime, status: BrowserStatus) {
        tab.status = status
        if (activeTab() === tab) pauseGate.setLoading(status == BrowserStatus.Loading)
        publishState()
    }

    fun publishState(pushDisplay: Boolean = false) {
        val active = activeTab() ?: run { mutableState.value = null; return }
        val previews = tabs.associate { it.id to it.toPreview() }
        val panel = active.toPanelState(
            sessionId = ownerSessionId.orEmpty(),
            tabs = tabs.map { it.toTabInfo() },
            picking = picking,
            numbers = numbers,
            manual = manual,
            selection = selection,
            revealSequence = revealSequence,
            tabPreviews = previews,
        )
        mutableState.value = panel
        if (pushDisplay) active.bridge?.display(panel, overlayTheme = overlayTheme)
    }

    fun closeTab(tabId: String) {
        val index = tabs.indexOfFirst { it.id == tabId }
        if (index < 0) return
        val removed = tabs.removeAt(index)
        val wasActive = removed.id == activeTabId
        if (wasActive) pauseGate.detach()
        removed.bridge?.close()
        removed.view?.let(::releaseWebView)
        if (tabs.isEmpty()) {
            release()
        } else if (wasActive) {
            activateTab(tabs[index.coerceAtMost(tabs.lastIndex)])
        } else {
            publishState()
        }
    }

    fun toggleDesktopMode() {
        val tab = activeTab() ?: return
        val view = tab.view ?: return
        tab.desktopMode = !tab.desktopMode
        val defaultUa = runCatching { WebSettings.getDefaultUserAgent(view.context) }
            .getOrDefault(view.settings.userAgentString.orEmpty())
        applyBrowserUserAgent(view.settings, tab.desktopMode, defaultUa)
        if (tab.url.isNotBlank()) {
            tab.loadProgress = 10
            invalidateTab(tab, tab.url, navigation = true)
            view.reload()
        } else {
            publishState()
        }
    }

    private fun applyPendingFailure(tab: BrowserTabRuntime, url: String, finished: Boolean) {
        val panel = tab.toPanelState(ownerSessionId.orEmpty(), emptyList(), picking, numbers, manual, selection)
        tab.invalidation.failureAt(panel, url, finished)?.let { tab.applyPanelOverlay(it) }
    }

    val navigation: BrowserNavigation = object : BrowserNavigation {
        override fun requested(view: WebView) {
            val tab = tabFor(view) ?: return
            tab.progress.requested(tab.snapshot?.documentId, view.url ?: tab.url)
        }

        override fun started(view: WebView, url: String) {
            val tab = tabFor(view) ?: return
            if (hostOf(tab.url) != hostOf(url)) tab.favicon = null
            tab.progress.started()
            tab.bridge?.reset()
            val panel = tab.toPanelState(ownerSessionId.orEmpty(), emptyList(), picking, numbers, manual, selection)
            tab.applyPanelOverlay(tab.invalidation.started(panel, url))
            tab.loadProgress = 15
            publishState()
        }

        override fun committed(view: WebView, url: String) {
            val tab = tabFor(view) ?: return
            tab.progress.committed(url)
            tab.url = url
            applyPendingFailure(tab, url, finished = false)
            tab.bridge?.injectCompatIfNeeded(url)
            tab.invalidation.commit(url)?.let { onTabSnapshot(tab, it) } ?: publishState()
        }

        override fun failed(view: WebView, failure: BrowserLoadFailure) {
            val tab = tabFor(view) ?: return
            val panel = tab.toPanelState(ownerSessionId.orEmpty(), emptyList(), picking, numbers, manual, selection)
            tab.invalidation.failed(panel, failure)?.let {
                tab.applyPanelOverlay(it)
                tab.loadProgress = 100
                publishState()
            }
        }

        override fun finished(view: WebView, url: String) {
            val tab = tabFor(view) ?: return
            applyPendingFailure(tab, url, finished = true)
            tab.loadProgress = 100
            if (tab.status == BrowserStatus.Failed) { publishState(); return }
            val finalUrl = view.url?.takeIf { it.isNotBlank() } ?: url
            tab.url = finalUrl
            tab.progress.finished(url, finalUrl)
            // 部分纯文本页（如 raw.githubusercontent.com）或缓存重定向不触发 doUpdateVisitedHistory，
            // onPageFinished 时兜底提交目标 URL 并催采一次快照，根治一直卡 page_loading。
            tab.invalidation.commit(finalUrl)?.let { onTabSnapshot(tab, it) }
            if (tab.bridge == null) {
                markTab(tab, BrowserStatus.Unavailable)
            } else {
                tab.bridge?.injectCompatIfNeeded(finalUrl)
                if (tab.snapshot == null) tab.bridge?.requestSnapshot()
                captureThumbnailFor(tab)
                publishState()
            }
        }

        override fun rendererGone(view: WebView) {
            val tab = tabFor(view) ?: return
            if (activeTab() === tab) pauseGate.detach()
            tab.bridge?.close(); tab.bridge = null; tab.view = null; tab.snapshot = null
            tab.status = BrowserStatus.RendererGone; selection = null
            publishState()
            releaseWebView(view)
        }

        override fun progress(view: WebView, progress: Int) {
            val tab = tabFor(view) ?: return
            tab.loadProgress = progress.coerceIn(0, 100)
            if (activeTab() === tab) publishState()
        }

        override fun title(view: WebView, title: String) {
            val tab = tabFor(view) ?: return
            tab.title = title
            publishState()
        }

        override fun favicon(view: WebView, icon: Bitmap?) {
            val tab = tabFor(view) ?: return
            if (icon == null || icon.isRecycled) return
            val copy = try {
                val maxIcon = 64
                if (icon.width > maxIcon || icon.height > maxIcon) {
                    Bitmap.createScaledBitmap(icon, maxIcon, maxIcon, true)
                } else {
                    icon.copy(Bitmap.Config.ARGB_8888, false)
                }
            } catch (err: Throwable) {
                Log.d(TAG, "favicon copy skipped: ${err.message}")
                null
            }
            if (copy != null) {
                tab.favicon = copy
                publishState()
            }
        }

        override fun createWindow(source: WebView, resultMsg: Message?): Boolean {
            val owner = activity ?: return false
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val newTab = createTab(owner, url = "", desktopMode = tabFor(source)?.desktopMode == true)
            newTab.loadProgress = 10
            newTab.status = BrowserStatus.Loading
            activateTab(newTab)
            transport.webView = newTab.view
            resultMsg.sendToTarget()
            return true
        }

        override fun closeWindow(view: WebView) {
            tabFor(view)?.let { closeTab(it.id) }
        }
    }

    internal companion object {
        const val MAX_TABS = 12
        private const val TAB_THUMB_MAX_EDGE = 360
        private const val TAG = "MioBrowser"

        private fun hostOf(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            return try {
                java.net.URI(trimmed).host
            } catch (_: Exception) {
                null
            }
        }

        internal fun selectAndInstallBridge(
            isolatedSupported: Boolean,
            installIsolated: () -> Unit,
            installCompat: () -> Unit,
        ): BrowserBridge.Mode {
            if (isolatedSupported) {
                try {
                    installIsolated()
                    return BrowserBridge.Mode.ISOLATED_WORLD
                } catch (_: Throwable) {
                    // 部分 WebView 虽宣告支持隔离世界但注册监听或注入可能抛异常，自动降级主世界兼容桥。
                }
            }
            installCompat()
            return BrowserBridge.Mode.COMPAT_MAIN_WORLD
        }
    }
}
