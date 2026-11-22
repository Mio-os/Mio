package com.mine.minechat.core.browser

import android.app.Activity
import android.webkit.WebView
import androidx.webkit.WebViewFeature
import com.mine.minechat.core.tools.webview.releaseWebView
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
    private var pageInvalidation = BrowserPageInvalidation()
    private var activity: Activity? = null
    private var foreground = false
    private var bridge: BrowserBridge? = null
    private var selectionSequence = 0L
    private val progress = BrowserNavigationProgress()
    private val pauseGate = BrowserPauseGate<WebView>(WebView::onPause, WebView::onResume)

    fun setForeground(owner: Activity, visible: Boolean) {
        if (visible && activity !== owner) { release(); activity = owner }
        if (activity === owner) { foreground = visible; pauseGate.setForeground(visible) }
    }

    fun setPanelVisible(sessionId: String, visible: Boolean) {
        if (mutableState.value?.sessionId == sessionId) pauseGate.setPanelVisible(visible)
    }

    fun destroy(owner: Activity) {
        if (activity !== owner) return
        release(); activity = null; foreground = false
    }

    fun close(sessionId: String) { if (mutableState.value?.sessionId == sessionId) release() }

    private fun release() {
        val view = mutableState.value?.view
        pauseGate.detach(); mutableState.value = null; bridge?.close(); bridge = null
        pageInvalidation = BrowserPageInvalidation()
        view?.let(::releaseWebView)
    }

    fun setNumbers(sessionId: String, enabled: Boolean) = updatePanel(sessionId) { it.copy(numbers = enabled) }

    fun setPicking(sessionId: String, enabled: Boolean) = updatePanel(sessionId) { it.copy(picking = enabled) }

    fun setManual(sessionId: String, enabled: Boolean) {
        val panel = mutableState.value?.takeIf { it.sessionId == sessionId && it.manual != enabled } ?: return
        val changed = panel.copy(manual = enabled, picking = false, selection = null)
        val documentId = panel.snapshot?.documentId
        val channel = bridge
        when {
            enabled -> mutableState.value = changed.copy(status = BrowserStatus.Manual).also { channel?.display(it) }
            panel.view == null -> mutableState.value = changed.copy(status = BrowserStatus.RendererGone)
            channel == null -> mutableState.value = changed.copy(status = BrowserStatus.Unavailable)
            else -> {
                mutableState.value = pageInvalidation.invalidate(changed)
                if (documentId != null) channel.reindex(documentId)
            }
        }
    }

    fun select(sessionId: String, id: Int) {
        val panel = mutableState.value?.takeIf { it.sessionId == sessionId } ?: return
        val snapshot = panel.snapshot ?: return
        pick(snapshot.documentId, id)
        bridge?.display(mutableState.value ?: return, id)
    }

    private fun updatePanel(sessionId: String, update: (BrowserPanelState) -> BrowserPanelState) {
        val current = mutableState.value?.takeIf { it.sessionId == sessionId } ?: return
        val updated = update(current)
        mutableState.value = updated
        bridge?.display(updated)
    }

    private fun pick(documentId: String, id: Int) {
        val panel = mutableState.value ?: return
        val snapshot = panel.snapshot?.takeIf { it.documentId == documentId } ?: return
        if (snapshot.elements.none { it.id == id }) return
        mutableState.value = panel.copy(
            picking = false,
            selection = BrowserSelection(snapshot.reference(id), ++selectionSequence),
        )
    }

    internal suspend fun open(sessionId: String, raw: String, trace: BrowserTraceCall? = null): BrowserResult = serialized(trace) {
        val url = browserUrl(raw) ?: return@serialized BrowserResult("invalid_url")
        val owner = activity?.takeIf { foreground } ?: return@serialized BrowserResult("needs_foreground")
        val existing = mutableState.value
        if (existing != null && existing.sessionId != sessionId) return@serialized BrowserResult("other_session")
        if (existing?.manual == true) return@serialized BrowserResult("manual_control")
        val previous = existing?.snapshot
        if (previous?.url == url) return@serialized BrowserResult("ready", previous)
        val view = existing?.view ?: create(owner, sessionId, url)
        val panel = checkNotNull(mutableState.value)
        mutableState.value = pageInvalidation.invalidate(panel, url, navigation = true)
        view.loadUrl(url)
        if (bridge == null) return@serialized BrowserResult("manual_only", url = url)
        state.awaitBrowserPage(panel, "ready") { foreground }
    }

    internal suspend fun navigate(sessionId: String, action: BrowserHistoryAction, trace: BrowserTraceCall? = null): BrowserResult = serialized(trace) {
        val reason = unavailable(sessionId, action = true, needsSnapshot = false)
        if (reason != null) return@serialized reason
        val panel = checkNotNull(mutableState.value)
        val view = checkNotNull(panel.view)
        if (!action.available(view)) return@serialized BrowserResult("no_history", panel.snapshot, url = panel.url)
        mutableState.value = pageInvalidation.invalidate(panel, navigation = true)
        action.dispatch(view)
        state.awaitBrowserPage(panel, "navigation_observed") { foreground }
    }

    internal suspend fun observe(sessionId: String, arguments: JsonObject, trace: BrowserTraceCall? = null): BrowserResult = serialized(trace) {
        val reason = unavailable(sessionId, action = false)
        if (reason != null) return@serialized reason
        val document = mutableState.value?.snapshot?.documentId
        val response = bridge?.request(observeContentCommand(arguments))
        mutableState.value.observationResult(document, response)
    }

    internal suspend fun act(sessionId: String, command: JsonObject, waitText: String, trace: BrowserTraceCall? = null): BrowserResult = serialized(trace) {
        val reason = unavailable(sessionId, action = true)
        if (reason != null) return@serialized reason
        val starting = mutableState.value ?: return@serialized BrowserResult("no_page")
        val previous = starting.snapshot ?: return@serialized BrowserResult("page_loading")
        val startNavigation = progress.generation
        val startRequest = progress.requests
        mutableState.value = starting.copy(status = BrowserStatus.Working)
        try {
            val request = if (waitText.isEmpty()) command else buildJsonObject {
                command.forEach { (key, value) -> put(key, value) }
                put("waitText", waitText)
            }
            val receipt = bridge?.request(request)
            val ack = receipt?.string("status")
            val click = command.string("action") == "click"
            if (ack != null && ack != "dispatched" && !(click && ack == "result_unconfirmed")) {
                val content = readPage()
                if (ack == "needs_visible_page") mark(BrowserStatus.NeedsVisiblePage)
                return@serialized BrowserResult(ack, mutableState.value?.snapshot, content)
            }
            val form = receipt?.formVerification()
            if (form != null && (!isActive(starting) || mutableState.value?.snapshot?.documentId != previous.documentId)) {
                return@serialized BrowserResult("result_unconfirmed")
            }
            val result = if (form != null && (waitText.isEmpty() || !form.verified)) {
                BrowserResult(form.status, mutableState.value?.snapshot, form = form)
            } else if (click || waitText.isEmpty()) {
                val evidence = if (waitText.isEmpty()) null else confirmActionText(starting, waitText, receipt)
                observeBrowserAction(previous, startNavigation, ack == "dispatched", click,
                    receipt?.boolean("topNavigationExpected") == true,
                    sample = { progress.sample(mutableState.value?.takeIf { isActive(starting) }, startRequest) },
                    readText = ::readPage,
                    measuredScroll = receipt?.string("scrollDocument") == previous.documentId).withClickText(evidence)
            } else {
                confirmActionText(starting, waitText, receipt).copy(form = form)
            }
            mutableState.value?.loadFailure?.toResult() ?: result.withScrollMeasurement(previous, receipt)
        } finally {
            if (mutableState.value?.status == BrowserStatus.Working) mark(BrowserStatus.Ready)
        }
    }

    private suspend fun confirmActionText(
        starting: BrowserPanelState,
        waitText: String,
        receipt: JsonObject?,
    ) = bridge.confirmBrowserText(waitText, receipt, active = { isActive(starting) }) {
        mutableState.value?.takeIf { it.view === starting.view && it.sessionId == starting.sessionId }
    }

    private fun isActive(starting: BrowserPanelState): Boolean {
        val panel = mutableState.value
        return foreground && panel?.sessionId == starting.sessionId && panel.view === starting.view &&
            !panel.manual && !panel.picking
    }

    private suspend fun readPage(): String? = bridge?.request(buildJsonObject { put("op", "observe") })?.string("text")

    private fun unavailable(sessionId: String, action: Boolean, needsSnapshot: Boolean = true): BrowserResult? {
        val panel = mutableState.value ?: return BrowserResult("no_page")
        return when {
            panel.sessionId != sessionId -> "other_session"
            !foreground -> "needs_foreground"
            panel.view == null -> "renderer_gone"
            bridge == null -> "manual_only"
            action && (panel.manual || panel.picking) -> "manual_control"
            needsSnapshot && panel.loadFailure != null -> return panel.loadFailure.toResult()
            needsSnapshot && panel.snapshot == null -> "page_loading"
            else -> null
        }?.let { BrowserResult(it) }
    }

    private fun create(owner: Activity, sessionId: String, url: String): WebView {
        val view = createBrowserView(owner, navigation)
        val compatible = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        if (compatible) {
            bridge = BrowserBridge(::snapshot, ::pick) {
                val panel = mutableState.value
                foreground && panel?.view === view && panel.status == BrowserStatus.Working && !panel.picking && !panel.manual
            }.also { it.install(view) }
        }
        mutableState.value = BrowserPanelState(sessionId, view, url)
        pauseGate.setLoading(true)
        pauseGate.attach(view)
        return view
    }

    private fun snapshot(snapshot: BrowserSnapshot) {
        val panel = mutableState.value ?: return
        if (panel.loadFailure != null || !pageInvalidation.accepts(snapshot)) return
        val changedPage = panel.snapshot?.documentId != snapshot.documentId
        val status = if (panel.status == BrowserStatus.Loading) BrowserStatus.Ready else panel.status
        val next = panel.copy(url = snapshot.url, snapshot = snapshot, status = status,
            picking = panel.picking && !changedPage, selection = panel.selection.takeUnless { changedPage })
        mutableState.value = next
        pauseGate.setLoading(next.status == BrowserStatus.Loading)
        if (changedPage) bridge?.display(next)
    }

    private fun mark(status: BrowserStatus) {
        mutableState.value = mutableState.value?.copy(status = status)
        pauseGate.setLoading(status == BrowserStatus.Loading)
    }

    private fun applyPendingLoadFailure(view: WebView, url: String, finished: Boolean = false) {
        val panel = mutableState.value?.takeIf { it.view === view } ?: return
        pageInvalidation.failureAt(panel, url, finished)?.let { mutableState.value = it }
    }

    private val navigation = object : BrowserNavigation {
        override fun requested(view: WebView) {
            val panel = mutableState.value?.takeIf { it.view === view } ?: return
            progress.requested(panel.snapshot?.documentId, view.url ?: panel.url)
        }

        override fun started(view: WebView, url: String) {
            val panel = mutableState.value?.takeIf { it.view === view } ?: return
            progress.started()
            bridge?.reset()
            mutableState.value = pageInvalidation.started(panel, url)
        }

        override fun committed(view: WebView, url: String) {
            if (mutableState.value?.view !== view) return
            progress.committed(url)
            applyPendingLoadFailure(view, url)
            pageInvalidation.commit(url)?.let(::snapshot)
        }

        override fun failed(view: WebView, failure: BrowserLoadFailure) {
            val panel = mutableState.value?.takeIf { it.view === view } ?: return
            pageInvalidation.failed(panel, failure)?.let { mutableState.value = it }
        }

        override fun finished(view: WebView, url: String) {
            applyPendingLoadFailure(view, url, finished = true)
            if (mutableState.value?.view !== view || mutableState.value?.status == BrowserStatus.Failed) return
            progress.finished(url, view.url)
            if (bridge == null) mark(BrowserStatus.Unavailable)
        }

        override fun rendererGone(view: WebView) {
            val panel = mutableState.value?.takeIf { it.view === view } ?: return
            pauseGate.detach(); bridge?.close(); bridge = null
            mutableState.value = panel.copy(view = null, snapshot = null, status = BrowserStatus.RendererGone, selection = null)
            releaseWebView(view)
        }
    }

    private suspend fun serialized(trace: BrowserTraceCall?, block: suspend () -> BrowserResult) = withContext(Dispatchers.Main.immediate) {
        operations.withLock {
            pauseGate.beginTool()
            try {
                if (trace == null) block() else trace.record({ state.value?.takeIf { it.sessionId == trace.sessionId }?.view }, block)
            } finally {
                pauseGate.setLoading(mutableState.value?.status == BrowserStatus.Loading); pauseGate.endTool()
            }
        }
    }
}
