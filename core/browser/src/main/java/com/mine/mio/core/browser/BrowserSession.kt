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

class BrowserSession {
    private val mutableState = MutableStateFlow<BrowserPanelState?>(null)
    val state = mutableState.asStateFlow()
    private val operations = Mutex()
    private val core = BrowserSessionCoordinator(mutableState)

    fun setForeground(owner: Activity, visible: Boolean) {
        if (visible && core.activity !== owner) { core.release(); core.activity = owner }
        if (core.activity === owner) { core.foreground = visible; core.pauseGate.setForeground(visible) }
    }

    fun setPanelVisible(sessionId: String, visible: Boolean) {
        if (core.ownerSessionId == sessionId) core.pauseGate.setPanelVisible(visible)
    }

    fun destroy(owner: Activity) {
        if (core.activity !== owner) return
        core.release(); core.activity = null; core.foreground = false
    }

    fun close(sessionId: String) { if (core.ownerSessionId == sessionId) core.release() }

    fun setNumbers(sessionId: String, enabled: Boolean) {
        if (core.ownerSessionId != sessionId) return
        core.numbers = enabled
        core.publishState(pushDisplay = true)
    }

    fun setPicking(sessionId: String, enabled: Boolean) {
        if (core.ownerSessionId != sessionId) return
        core.picking = enabled
        core.publishState(pushDisplay = true)
    }

    fun setManual(sessionId: String, enabled: Boolean) {
        if (core.ownerSessionId != sessionId || core.manual == enabled) return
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

    fun select(sessionId: String, id: Int) {
        if (core.ownerSessionId != sessionId) return
        val tab = core.activeTab() ?: return
        val snapshot = tab.snapshot ?: return
        core.pick(tab, snapshot.documentId, id)
        mutableState.value?.let { tab.bridge?.display(it, id) }
    }

    // ---- 真浏览器用户操作面（地址栏、导航、多标签、桌面版 UA、手动开启） ----

    fun openManual(sessionId: String, rawUrl: String = "") {
        val owner = core.activity ?: return
        if (core.ownerSessionId != null && core.ownerSessionId != sessionId) {
            if (core.activeTab()?.status == BrowserStatus.Working) return
            core.ownerSessionId = sessionId
        }
        if (core.ownerSessionId == null) core.ownerSessionId = sessionId
        val targetUrl = resolveAddressInput(rawUrl).orEmpty()
        if (core.tabs.isEmpty()) {
            val tab = core.createTab(owner, targetUrl)
            core.activateTab(tab)
            if (targetUrl.isNotBlank()) tab.view?.loadUrl(targetUrl)
        } else if (targetUrl.isNotBlank()) {
            navigateUser(sessionId, targetUrl)
        } else {
            core.publishState()
        }
    }

    fun navigateUser(sessionId: String, rawInput: String) {
        if (core.ownerSessionId != sessionId) return
        val targetUrl = resolveAddressInput(rawInput) ?: return
        val owner = core.activity ?: return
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

    fun goBackUser(sessionId: String) {
        if (core.ownerSessionId != sessionId) return
        val tab = core.activeTab() ?: return
        val view = tab.view ?: return
        if (!view.canGoBack()) return
        core.invalidateTab(tab, tab.url, navigation = true)
        view.goBack()
    }

    fun goForwardUser(sessionId: String) {
        if (core.ownerSessionId != sessionId) return
        val tab = core.activeTab() ?: return
        val view = tab.view ?: return
        if (!view.canGoForward()) return
        core.invalidateTab(tab, tab.url, navigation = true)
        view.goForward()
    }

    fun reloadOrStopUser(sessionId: String) {
        if (core.ownerSessionId != sessionId) return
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

    fun newTabUser(sessionId: String, rawUrl: String = "") {
        if (core.ownerSessionId != sessionId) return
        val owner = core.activity ?: return
        val targetUrl = resolveAddressInput(rawUrl).orEmpty()
        val tab = core.createTab(owner, targetUrl)
        core.activateTab(tab)
        if (targetUrl.isNotBlank()) tab.view?.loadUrl(targetUrl)
    }

    fun switchTabUser(sessionId: String, tabId: String) {
        if (core.ownerSessionId != sessionId || core.activeTabId == tabId) return
        val target = core.tabs.firstOrNull { it.id == tabId } ?: return
        core.activateTab(target)
    }

    fun closeTabUser(sessionId: String, tabId: String) = core.closeTab(sessionId, tabId)

    fun toggleDesktopMode(sessionId: String) = core.toggleDesktopMode(sessionId)

    // ---- Agent 工具执行面（保持既有契约 100% 兼容） ----

    internal suspend fun open(sessionId: String, raw: String, trace: BrowserTraceCall? = null): BrowserResult = serialized(trace) {
        val url = browserUrl(raw) ?: return@serialized BrowserResult("invalid_url")
        val owner = core.activity?.takeIf { core.foreground } ?: return@serialized BrowserResult("needs_foreground")
        if (core.ownerSessionId != null && core.ownerSessionId != sessionId) return@serialized BrowserResult("other_session")
        if (core.manual) return@serialized BrowserResult("manual_control")
        core.ownerSessionId = sessionId
        val tab = core.activeTab() ?: core.createTab(owner, url).also(core::activateTab)
        if (tab.snapshot?.url == url) return@serialized BrowserResult("ready", tab.snapshot)
        val view = tab.view ?: createBrowserView(owner, core.navigation, tab.desktopMode).also {
            tab.view = it; tab.bridge = core.attachBridge(tab, it); core.pauseGate.attach(it)
        }
        val before = checkNotNull(mutableState.value)
        tab.loadProgress = 10
        core.invalidateTab(tab, url, navigation = true)
        view.loadUrl(url)
        if (tab.bridge == null) return@serialized BrowserResult("manual_only", url = url)
        state.awaitBrowserPage(before, "ready") { core.foreground }
    }

    internal suspend fun navigate(sessionId: String, action: BrowserHistoryAction, trace: BrowserTraceCall? = null): BrowserResult = serialized(trace) {
        val reason = unavailable(sessionId, action = true, needsSnapshot = false)
        if (reason != null) return@serialized reason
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
        val reason = unavailable(sessionId, action = false)
        if (reason != null) return@serialized reason
        val tab = checkNotNull(core.activeTab())
        val document = tab.snapshot?.documentId
        val response = tab.bridge?.request(observeContentCommand(arguments))
        mutableState.value.observationResult(document, response)
    }

    internal suspend fun act(sessionId: String, command: JsonObject, waitText: String, trace: BrowserTraceCall? = null): BrowserResult = serialized(trace) {
        val reason = unavailable(sessionId, action = true)
        if (reason != null) return@serialized reason
        val starting = mutableState.value ?: return@serialized BrowserResult("no_page")
        val tab = core.activeTab() ?: return@serialized BrowserResult("no_page")
        val previous = tab.snapshot ?: return@serialized BrowserResult("page_loading")
        val startNavigation = tab.progress.generation
        val startRequest = tab.progress.requests
        tab.status = BrowserStatus.Working
        core.publishState()
        try {
            val request = if (waitText.isEmpty()) command else buildJsonObject {
                command.forEach { (key, value) -> put(key, value) }
                put("waitText", waitText)
            }
            val receipt = tab.bridge?.request(request)
            val ack = receipt?.string("status")
            val click = command.string("action") == "click"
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
            mutableState.value?.takeIf { it.view === starting.view && it.sessionId == starting.sessionId }
        }

    private fun isActive(starting: BrowserPanelState): Boolean {
        val panel = mutableState.value
        return core.foreground && panel?.sessionId == starting.sessionId && panel.view === starting.view && !panel.manual && !panel.picking
    }

    private suspend fun readPage(tab: BrowserTabRuntime): String? =
        tab.bridge?.request(buildJsonObject { put("op", "observe") })?.string("text")

    private fun unavailable(sessionId: String, action: Boolean, needsSnapshot: Boolean = true): BrowserResult? {
        val panel = mutableState.value ?: return BrowserResult("no_page")
        val tab = core.activeTab() ?: return BrowserResult("no_page")
        return when {
            panel.sessionId != sessionId -> "other_session"
            !core.foreground -> "needs_foreground"
            tab.view == null -> "renderer_gone"
            tab.bridge == null -> "manual_only"
            action && (core.manual || core.picking) -> "manual_control"
            needsSnapshot && tab.loadFailure != null -> return tab.loadFailure!!.toResult()
            needsSnapshot && tab.snapshot == null -> "page_loading"
            else -> null
        }?.let { BrowserResult(it) }
    }

    private suspend fun serialized(trace: BrowserTraceCall?, block: suspend () -> BrowserResult) = withContext(Dispatchers.Main.immediate) {
        operations.withLock {
            core.pauseGate.beginTool()
            try {
                if (trace == null) block() else trace.record({ core.activeTab()?.view }, block)
            } finally {
                core.pauseGate.setLoading(core.activeTab()?.status == BrowserStatus.Loading); core.pauseGate.endTool()
            }
        }
    }
}
