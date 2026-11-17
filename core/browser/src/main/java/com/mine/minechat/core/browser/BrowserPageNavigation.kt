package com.mine.minechat.core.browser

import android.webkit.WebView
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal enum class BrowserHistoryAction(val wireName: String, private val offset: Int) {
    Back("back", -1), Forward("forward", 1), Reload("reload", 0);

    fun available(view: WebView): Boolean = offset == 0 || view.canGoBackOrForward(offset)

    fun dispatch(view: WebView) {
        if (offset == 0) view.reload() else view.goBackOrForward(offset)
    }
}

/** The outgoing index can still publish while WebView is committing a history change. */
internal class BrowserPageInvalidation {
    private var invalidatedId: String? = null
    private var awaitingCommit = false
    private var committedUrl: String? = null
    private var candidate: BrowserSnapshot? = null

    fun invalidate(panel: BrowserPanelState, url: String = panel.url, navigation: Boolean = false): BrowserPanelState {
        panel.snapshot?.let { invalidatedId = it.documentId }
        if (navigation) {
            awaitingCommit = true
            committedUrl = null
            candidate = null
        }
        return panel.copy(url = url, snapshot = null, status = if (panel.manual) BrowserStatus.Manual else BrowserStatus.Loading,
            picking = false, selection = null)
    }

    fun accepts(snapshot: BrowserSnapshot): Boolean {
        if (snapshot.documentId == invalidatedId) return false
        if (awaitingCommit && snapshot.url != committedUrl) {
            candidate = snapshot
            return false
        }
        awaitingCommit = false
        candidate = null
        return true
    }

    fun commit(url: String): BrowserSnapshot? {
        if (!awaitingCommit) return null
        committedUrl = url
        return candidate?.takeIf { it.url == url }
    }
}

internal suspend fun StateFlow<BrowserPanelState?>.awaitBrowserPage(
    owner: BrowserPanelState,
    success: String,
    foreground: () -> Boolean,
): BrowserResult {
    fun belongs(panel: BrowserPanelState?) = panel?.sessionId == owner.sessionId && panel.view === owner.view
    withTimeoutOrNull(9_000) {
        first { panel ->
            !belongs(panel) || !foreground() || panel?.manual == true ||
                panel?.status == BrowserStatus.Failed || panel?.snapshot != null
        }
    }
    val current = value
    if (!foreground()) return BrowserResult("needs_foreground")
    if (current?.sessionId == owner.sessionId && current.status == BrowserStatus.RendererGone) {
        return BrowserResult("renderer_gone")
    }
    if (current == null || !belongs(current)) return BrowserResult("result_unconfirmed")
    if (current.manual) return BrowserResult("manual_control")
    return when {
        current.status == BrowserStatus.Failed -> BrowserResult("load_failed", url = current.url)
        current.snapshot == null -> BrowserResult("page_loading", url = current.url)
        else -> BrowserResult(success, current.snapshot)
    }
}
