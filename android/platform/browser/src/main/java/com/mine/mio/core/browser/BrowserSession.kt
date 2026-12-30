package com.mine.mio.core.browser

import android.app.Activity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 全局共享浏览器会话：全 App 唯一多标签浏览器实例与 MioBrowser Cookie 池，所有会话共享查看与操作，
// 仅在工具执行期按 operations 互斥串行，不再按单会话锁死。
class BrowserSession {
    internal val mutableState = MutableStateFlow<BrowserPanelState?>(null)
    val state = mutableState.asStateFlow()
    private val operations = Mutex()
    internal val core = BrowserSessionCoordinator(mutableState)

    fun setForeground(owner: Activity, visible: Boolean) {
        if (visible && core.activity !== owner) { core.release(); core.activity = owner }
        if (core.activity === owner) { core.foreground = visible; core.pauseGate.setForeground(visible) }
    }

    fun setPanelVisible(visible: Boolean) = core.pauseGate.setPanelVisible(visible)

    fun destroy(owner: Activity) {
        if (core.activity !== owner) return
        core.release(); core.activity = null; core.foreground = false
    }

    fun close() = core.release()

    /**
     * 极端低内存回收专用：仅在无工具占用、非人工接管、非用户主动交互且主界面不在前台时释放纯 AI 遗留 WebView。
     */
    fun closeIfIdle(): Boolean {
        if (operations.isLocked || core.manual || core.userOpened || core.foreground || core.tabs.isEmpty()) return false
        core.release()
        return true
    }

    fun setNumbers(enabled: Boolean) {
        if (core.tabs.isEmpty()) return
        core.numbers = enabled
        core.publishState(pushDisplay = true)
    }

    fun setPicking(enabled: Boolean) {
        if (core.tabs.isEmpty()) return
        core.picking = enabled
        core.publishState(pushDisplay = true)
    }

    fun setManual(enabled: Boolean) {
        if (core.manual == enabled) return
        val tab = core.activeTab() ?: return
        core.manual = enabled; core.picking = false; core.selection = null
        val documentId = tab.snapshot?.documentId
        when {
            enabled -> { tab.status = BrowserStatus.Manual; core.publishState(pushDisplay = true) }
            tab.view == null -> { tab.status = BrowserStatus.RendererGone; core.publishState() }
            tab.bridge == null -> { tab.status = BrowserStatus.Unavailable; core.publishState() }
            else -> {
                core.invalidateTab(tab, tab.url, navigation = false)
                if (documentId != null) tab.bridge?.reindex(documentId)
            }
        }
    }

    fun setOverlayTheme(theme: BrowserOverlayTheme) {
        if (core.overlayTheme == theme) return
        core.overlayTheme = theme
        core.activeTab()?.bridge?.updateOverlayTheme(theme)
    }

    fun select(id: Int) {
        val tab = core.activeTab() ?: return
        val snapshot = tab.snapshot ?: return
        core.pick(tab, snapshot.documentId, id)
        mutableState.value?.let { tab.bridge?.display(it, id, core.overlayTheme) }
    }

    // ---- 全局共享真浏览器用户操作面（从右上角后台中心或浏览器壳直达） ----

    fun openManual(sessionId: String = "", rawUrl: String = "") {
        val owner = core.activity ?: return
        core.userOpened = true
        if (sessionId.isNotBlank()) core.ownerSessionId = sessionId
        val targetUrl = resolveAddressInput(rawUrl).orEmpty()
        core.revealSequence++
        if (core.tabs.isEmpty()) {
            val tab = core.createTab(owner, targetUrl)
            core.activateTab(tab)
            if (targetUrl.isNotBlank()) tab.view?.loadUrl(targetUrl)
        } else if (targetUrl.isNotBlank()) {
            navigateUser(targetUrl)
        } else {
            core.publishState()
        }
    }

    fun navigateUser(rawInput: String) {
        val targetUrl = resolveAddressInput(rawInput) ?: return
        val owner = core.activity ?: return
        core.userOpened = true
        val tab = core.activeTab() ?: core.createTab(owner, targetUrl).also(core::activateTab)
        val view = tab.view ?: createBrowserView(owner, core.navigation, tab.desktopMode).also { created ->
            tab.view = created
            tab.bridge = core.attachBridge(tab, created)
            core.pauseGate.attach(created)
        }
        tab.loadProgress = 10
        core.invalidateTab(tab, targetUrl, navigation = true)
        view.loadUrl(targetUrl)
    }

    fun goBackUser() {
        val tab = core.activeTab() ?: return
        val view = tab.view ?: return
        if (!view.canGoBack()) return
        core.invalidateTab(tab, tab.url, navigation = true)
        view.goBack()
    }

    fun goForwardUser() {
        val tab = core.activeTab() ?: return
        val view = tab.view ?: return
        if (!view.canGoForward()) return
        core.invalidateTab(tab, tab.url, navigation = true)
        view.goForward()
    }

    fun reloadOrStopUser() {
        val tab = core.activeTab() ?: return
        val view = tab.view ?: return
        if (tab.status == BrowserStatus.Loading && tab.loadProgress in 1..99) {
            view.stopLoading()
            tab.loadProgress = 100
            tab.status = if (core.manual) BrowserStatus.Manual else BrowserStatus.Ready
            core.publishState()
        } else if (tab.url.isNotBlank()) {
            tab.loadProgress = 10
            core.invalidateTab(tab, tab.url, navigation = true)
            view.reload()
        }
    }

    fun newTabUser(rawUrl: String = "") {
        val owner = core.activity ?: return
        core.userOpened = true
        val targetUrl = resolveAddressInput(rawUrl).orEmpty()
        val tab = core.createTab(owner, targetUrl)
        core.activateTab(tab)
        if (targetUrl.isNotBlank()) tab.view?.loadUrl(targetUrl)
    }

    fun switchTabUser(tabId: String) {
        core.userOpened = true
        if (core.activeTabId == tabId) return
        val target = core.tabs.firstOrNull { it.id == tabId } ?: return
        core.activateTab(target)
    }

    fun closeTabUser(tabId: String) = core.closeTab(tabId)

    fun toggleDesktopMode() = core.toggleDesktopMode()

    fun captureTabThumbnail() = core.captureActiveTabThumbnail()

    // ---- Agent 工具执行面（全局共享，按 operations 互斥串行） ----

    internal suspend fun open(
        sessionId: String,
        raw: String,
        trace: BrowserTraceCall? = null,
        desktop: Boolean? = null,
    ): BrowserResult = serialized(trace) {
        val url = browserUrl(raw) ?: return@serialized BrowserResult("invalid_url")
        val owner = core.activity?.takeIf { core.foreground } ?: return@serialized BrowserResult("needs_foreground")
        if (core.manual) return@serialized BrowserResult("manual_control")
        core.ownerSessionId = sessionId
        var createdNewTab = false
        val tab = selectBrowserOpenTab(core.activeTab(), desktop) { desktopMode ->
            createdNewTab = true
            core.createTab(owner, url, desktopMode).also(core::activateTab)
        }
        if (tab.snapshot?.url == url) return@serialized BrowserResult("ready", tab.snapshot)
        val view = tab.view ?: createBrowserView(owner, core.navigation, tab.desktopMode).also {
            tab.view = it; tab.bridge = core.attachBridge(tab, it); core.pauseGate.attach(it)
        }
        failIfBridgeMissing(tab, url, createdNewTab)?.let { return@serialized it }
        val before = checkNotNull(mutableState.value)
        tab.loadProgress = 10
        core.invalidateTab(tab, url, navigation = true)
        view.loadUrl(url)
        state.awaitBrowserPage(before, "ready") { core.foreground }
    }

    internal suspend fun navigate(sessionId: String, action: BrowserHistoryAction, trace: BrowserTraceCall? = null): BrowserResult = serialized(trace) {
        val reason = unavailable(action = true, needsSnapshot = false)
        if (reason != null) return@serialized reason
        core.ownerSessionId = sessionId
        val tab = checkNotNull(core.activeTab())
        val view = checkNotNull(tab.view)
        if (!action.available(view)) return@serialized BrowserResult("no_history", tab.snapshot, url = tab.url)
        val before = checkNotNull(mutableState.value)
        tab.loadProgress = 10
        core.invalidateTab(tab, tab.url, navigation = true)
        action.dispatch(view)
        state.awaitBrowserPage(before, "navigation_observed") { core.foreground }
    }

    internal suspend fun observe(sessionId: String, arguments: JsonObject, trace: BrowserTraceCall? = null): BrowserResult = serialized(trace) {
        val reason = unavailable(action = false)
        if (reason != null) return@serialized reason
        core.ownerSessionId = sessionId
        val tab = checkNotNull(core.activeTab())
        val document = tab.snapshot?.documentId
        val response = tab.bridge?.request(observeContentCommand(arguments))
        mutableState.value.observationResult(document, response)
    }

    internal suspend fun act(sessionId: String, command: JsonObject, waitText: String, trace: BrowserTraceCall? = null): BrowserResult = serialized(trace) {
        val reason = unavailable(action = true)
        if (reason != null) return@serialized reason
        core.ownerSessionId = sessionId
        val starting = mutableState.value ?: return@serialized BrowserResult("no_page")
        val tab = core.activeTab() ?: return@serialized BrowserResult("no_page")
        val previous = tab.snapshot ?: return@serialized BrowserResult("page_loading")
        val startNavigation = tab.progress.generation
        val startRequest = tab.progress.requests
        tab.status = BrowserStatus.Working
        core.publishState()
        try {
            val click = command.string("action") == "click"
            val request = buildJsonObject {
                command.forEach { (key, value) -> put(key, value) }
                if (waitText.isNotEmpty()) put("waitText", waitText)
                if (click) put("nativeTap", true)
            }
            val receipt = tab.bridge?.request(request)
            val rawAck = receipt?.string("status")
            val ack = if (rawAck == "native_tap_ready") {
                completeNativeTapOrFallback(tab.view, tab.bridge, receipt, command, waitText)
            } else rawAck
            if (ack != null && ack != "dispatched" && !(click && ack == "result_unconfirmed")) {
                val content = readPage(tab)
                if (ack == "needs_visible_page") core.markTab(tab, BrowserStatus.NeedsVisiblePage)
                return@serialized BrowserResult(ack, tab.snapshot, content)
            }
            val form = receipt?.formVerification()
            if (form != null && (!isActive(starting) || tab.snapshot?.documentId != previous.documentId)) {
                return@serialized BrowserResult("result_unconfirmed")
            }
            val result = if (form != null && (waitText.isEmpty() || !form.verified)) {
                BrowserResult(form.status, tab.snapshot, form = form)
            } else if (click || waitText.isEmpty()) {
                val evidence = if (waitText.isEmpty()) null else confirmActionText(starting, tab, waitText, receipt)
                observeBrowserAction(
                    previous, startNavigation, ack == "dispatched", click,
                    receipt?.boolean("topNavigationExpected") == true,
                    sample = { tab.progress.sample(mutableState.value?.takeIf { isActive(starting) }, startRequest) },
                    readText = { readPage(tab) },
                    measuredScroll = receipt?.string("scrollDocument") == previous.documentId,
                ).withClickText(evidence)
            } else {
                confirmActionText(starting, tab, waitText, receipt).copy(form = form)
            }
            tab.loadFailure?.toResult() ?: result.withScrollMeasurement(previous, receipt)
        } finally {
            if (tab.status == BrowserStatus.Working) core.markTab(tab, BrowserStatus.Ready)
        }
    }

    private suspend fun confirmActionText(starting: BrowserPanelState, tab: BrowserTabRuntime, waitText: String, receipt: JsonObject?) =
        tab.bridge.confirmBrowserText(waitText, receipt, active = { isActive(starting) }) {
            mutableState.value?.takeIf { it.view === starting.view }
        }

    private fun isActive(starting: BrowserPanelState): Boolean {
        val panel = mutableState.value ?: return false
        return core.foreground && panel.view === starting.view && !panel.manual && !panel.picking
    }

    private suspend fun readPage(tab: BrowserTabRuntime): String? =
        tab.bridge?.request(buildJsonObject { put("op", "observe") })?.string("text")

    internal fun failIfBridgeMissing(
        tab: BrowserTabRuntime,
        url: String,
        createdNewTab: Boolean,
    ): BrowserResult? {
        if (tab.bridge != null) return null
        if (createdNewTab) core.closeTab(tab.id)
        return BrowserResult("manual_only", url = url)
    }

    internal fun unavailable(
        action: Boolean,
        needsSnapshot: Boolean = true,
        needsBridge: Boolean = true,
    ): BrowserResult? {
        val tab = core.activeTab() ?: return BrowserResult("no_page")
        return evaluateUnavailableStatus(
            foreground = core.foreground,
            hasView = tab.view != null,
            hasBridge = tab.bridge != null,
            manual = core.manual,
            picking = core.picking,
            loadFailure = tab.loadFailure,
            hasSnapshot = tab.snapshot != null,
            action = action,
            needsSnapshot = needsSnapshot,
            needsBridge = needsBridge,
        )
    }

    internal suspend fun <T> runSerialized(block: suspend () -> T): T = withContext(Dispatchers.Main.immediate) {
        operations.withLock {
            core.pauseGate.beginTool()
            try {
                block()
            } finally {
                core.pauseGate.setLoading(core.activeTab()?.status == BrowserStatus.Loading); core.pauseGate.endTool()
            }
        }
    }

    private suspend fun serialized(trace: BrowserTraceCall?, block: suspend () -> BrowserResult) = runSerialized {
        if (trace == null) block() else trace.record({ core.activeTab()?.view }, block)
    }
}

internal fun evaluateUnavailableStatus(
    foreground: Boolean,
    hasView: Boolean,
    hasBridge: Boolean,
    manual: Boolean,
    picking: Boolean,
    loadFailure: BrowserLoadFailure?,
    hasSnapshot: Boolean,
    action: Boolean,
    needsSnapshot: Boolean = true,
    needsBridge: Boolean = true,
): BrowserResult? = when {
    !foreground -> BrowserResult("needs_foreground")
    !hasView -> BrowserResult("renderer_gone")
    needsBridge && !hasBridge -> BrowserResult("manual_only")
    action && (manual || picking) -> BrowserResult("manual_control")
    needsSnapshot && loadFailure != null -> loadFailure.toResult()
    needsSnapshot && !hasSnapshot -> BrowserResult("page_loading")
    else -> null
}
