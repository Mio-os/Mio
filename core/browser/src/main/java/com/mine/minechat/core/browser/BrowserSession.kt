package com.mine.minechat.core.browser

import android.app.Activity
import android.webkit.WebView
import androidx.webkit.WebViewFeature
import com.mine.minechat.core.tools.webview.releaseWebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    private var navigationCount = 0L

    fun setForeground(owner: Activity, visible: Boolean) {
        if (visible && activity !== owner) {
            release()
            activity = owner
        }
        if (activity === owner) foreground = visible
    }

    fun destroy(owner: Activity) {
        if (activity !== owner) return
        release()
        activity = null
        foreground = false
    }

    fun close(sessionId: String) {
        if (mutableState.value?.sessionId == sessionId) release()
    }

    private fun release() {
        val view = mutableState.value?.view
        mutableState.value = null
        bridge?.close()
        bridge = null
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

    internal suspend fun open(sessionId: String, raw: String): BrowserResult = serialized {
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

    internal suspend fun navigate(sessionId: String, action: BrowserHistoryAction): BrowserResult = serialized {
        val reason = unavailable(sessionId, action = true, needsSnapshot = false)
        if (reason != null) return@serialized BrowserResult(reason)
        val panel = checkNotNull(mutableState.value)
        val view = checkNotNull(panel.view)
        if (!action.available(view)) return@serialized BrowserResult("no_history", panel.snapshot, url = panel.url)
        mutableState.value = pageInvalidation.invalidate(panel, navigation = true)
        action.dispatch(view)
        state.awaitBrowserPage(panel, "navigation_observed") { foreground }
    }

    internal suspend fun observe(sessionId: String, arguments: JsonObject): BrowserResult = serialized {
        val reason = unavailable(sessionId, action = false)
        if (reason != null) return@serialized BrowserResult(reason)
        val document = mutableState.value?.snapshot?.documentId
        val response = bridge?.request(observeContentCommand(arguments))
        mutableState.value.observationResult(document, response)
    }

    internal suspend fun act(sessionId: String, command: JsonObject, waitText: String): BrowserResult = serialized {
        val reason = unavailable(sessionId, action = true)
        if (reason != null) return@serialized BrowserResult(reason)
        val starting = mutableState.value ?: return@serialized BrowserResult("no_page")
        val previous = starting.snapshot ?: return@serialized BrowserResult("page_loading")
        val startNavigation = navigationCount
        mutableState.value = starting.copy(status = BrowserStatus.Working)
        try {
            val request = if (waitText.isEmpty()) command else buildJsonObject {
                command.forEach { (key, value) -> put(key, value) }
                put("waitText", waitText)
            }
            val receipt = bridge?.request(request)
            val ack = receipt?.string("status")
            if (ack != null && ack != "dispatched") {
                val content = readPage()
                if (ack == "needs_visible_page") mark(BrowserStatus.NeedsVisiblePage)
                return@serialized BrowserResult(ack, mutableState.value?.snapshot, content)
            }
            val form = receipt?.formVerification()
            if (form != null && (!isActive(starting) || mutableState.value?.snapshot?.documentId != previous.documentId)) {
                return@serialized BrowserResult("result_unconfirmed")
            }
            if (form != null && (waitText.isEmpty() || !form.verified)) {
                BrowserResult(form.status, mutableState.value?.snapshot, form = form)
            } else if (waitText.isEmpty()) {
                observeAction(sessionId, previous, startNavigation, ack)
            } else {
                confirmActionText(starting, waitText, receipt).copy(form = form)
            }
        } finally {
            if (mutableState.value?.status == BrowserStatus.Working) mark(BrowserStatus.Ready)
        }
    }

    private suspend fun observeAction(
        sessionId: String,
        previous: BrowserSnapshot,
        startNavigation: Long,
        ack: String?,
    ): BrowserResult {
        val deadline = android.os.SystemClock.uptimeMillis() + 550
        do {
            if (!foreground || mutableState.value?.sessionId != sessionId || mutableState.value?.manual == true) {
                return BrowserResult("result_unconfirmed")
            }
            val text = if (mutableState.value?.snapshot == null) null else readPage()
            val now = mutableState.value?.snapshot
            if (now != null) {
                if (now.documentId != previous.documentId || now.url != previous.url) return BrowserResult("navigation_observed", now, text)
                if (now.elements != previous.elements || now.revision != previous.revision) return BrowserResult("page_changed", now, text)
            }
            if (android.os.SystemClock.uptimeMillis() < deadline) delay(110)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        val status = if (ack == null || navigationCount != startNavigation) "result_unconfirmed" else "dispatched"
        return BrowserResult(status, mutableState.value?.snapshot)
    }

    private suspend fun confirmActionText(
        starting: BrowserPanelState,
        waitText: String,
        receipt: JsonObject?,
    ): BrowserResult {
        val observe = buildJsonObject {
            put("op", "observe")
            put("waitText", waitText)
            receipt?.get("frameWait")?.let { put("frameWait", it) }
        }
        val result = awaitNewBrowserText(
            receipt?.boolean("waitTextPresentBefore"),
            active = { isActive(starting) },
        ) {
            val reply = bridge?.request(observe)
            BrowserTextSample(reply?.boolean("waitTextPresent"), mutableState.value?.snapshot, reply?.string("text"))
        }
        val current = mutableState.value?.takeIf { it.view === starting.view && it.sessionId == starting.sessionId }
        return if (result.snapshot == null && current != null) result.copy(snapshot = current.snapshot) else result
    }

    private fun isActive(starting: BrowserPanelState): Boolean {
        val panel = mutableState.value
        return foreground && panel?.sessionId == starting.sessionId && panel.view === starting.view &&
            !panel.manual && !panel.picking
    }

    private suspend fun readPage(): String? = bridge?.request(buildJsonObject { put("op", "observe") })?.string("text")

    private fun unavailable(sessionId: String, action: Boolean, needsSnapshot: Boolean = true): String? {
        val panel = mutableState.value ?: return "no_page"
        return when {
            panel.sessionId != sessionId -> "other_session"
            !foreground -> "needs_foreground"
            panel.view == null -> "renderer_gone"
            bridge == null -> "manual_only"
            action && (panel.manual || panel.picking) -> "manual_control"
            needsSnapshot && panel.status == BrowserStatus.Failed -> "load_failed"
            needsSnapshot && panel.snapshot == null -> "page_loading"
            else -> null
        }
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
        return view
    }

    private fun snapshot(snapshot: BrowserSnapshot) {
        if (!pageInvalidation.accepts(snapshot)) return
        val panel = mutableState.value ?: return
        val changedPage = panel.snapshot?.documentId != snapshot.documentId
        val status = if (panel.status == BrowserStatus.Loading) BrowserStatus.Ready else panel.status
        val next = panel.copy(url = snapshot.url, snapshot = snapshot, status = status,
            picking = panel.picking && !changedPage, selection = panel.selection.takeUnless { changedPage })
        mutableState.value = next
        if (changedPage) bridge?.display(next)
    }

    private fun mark(status: BrowserStatus) {
        mutableState.value = mutableState.value?.copy(status = status)
    }

    private val navigation = object : BrowserNavigation {
        override fun started(view: WebView, url: String) {
            val panel = mutableState.value?.takeIf { it.view === view } ?: return
            navigationCount++
            bridge?.reset()
            mutableState.value = pageInvalidation.invalidate(panel, url, navigation = true)
        }

        override fun committed(view: WebView, url: String) {
            if (mutableState.value?.view === view) pageInvalidation.commit(url)?.let(::snapshot)
        }

        override fun failed(view: WebView) {
            if (mutableState.value?.view === view) mark(BrowserStatus.Failed)
        }

        override fun finished(view: WebView) {
            if (mutableState.value?.view !== view || mutableState.value?.status == BrowserStatus.Failed) return
            if (bridge == null) mark(BrowserStatus.Unavailable)
        }

        override fun rendererGone(view: WebView) {
            val panel = mutableState.value?.takeIf { it.view === view } ?: return
            bridge?.close()
            bridge = null
            mutableState.value = panel.copy(view = null, snapshot = null, status = BrowserStatus.RendererGone, selection = null)
            releaseWebView(view)
        }
    }

    private suspend fun <T> serialized(block: suspend () -> T): T = withContext(Dispatchers.Main.immediate) {
        operations.withLock { block() }
    }
}
