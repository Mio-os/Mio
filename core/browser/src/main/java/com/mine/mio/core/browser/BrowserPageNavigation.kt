package com.mine.mio.core.browser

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
    private var pendingFailure: BrowserLoadFailure? = null
    private var pendingCertificate: BrowserLoadFailure? = null
    private var departingUrl: String? = null

    fun invalidate(panel: BrowserPanelState, url: String = panel.url, navigation: Boolean = false): BrowserPanelState {
        panel.snapshot?.let { invalidatedId = it.documentId }
        if (navigation) {
            awaitingCommit = true
            committedUrl = null
            candidate = null
            pendingFailure = null
            pendingCertificate = null
            departingUrl = panel.url.takeUnless { it == url }
        }
        val failure = panel.loadFailure.takeUnless { navigation }
        val status = when {
            panel.manual -> BrowserStatus.Manual
            failure != null -> BrowserStatus.Failed
            else -> BrowserStatus.Loading
        }
        return panel.copy(url = url, snapshot = null, status = status, loadFailure = failure, picking = false, selection = null)
    }

    fun started(panel: BrowserPanelState, url: String): BrowserPanelState {
        val early = pendingFailure?.takeIf { it.matches(url) }
        val certificate = pendingCertificate?.takeIf { it.matches(url) }
        val departure = departingUrl
        val loading = invalidate(panel, url, navigation = true)
        pendingCertificate = certificate
        if (panel.url == url) departingUrl = departure
        return early?.let { loading.withFailure(it) } ?: loading
    }

    // A redirect's resource callback can precede its top-level URL callback.
    fun failed(panel: BrowserPanelState, failure: BrowserLoadFailure): BrowserPanelState? {
        if (failure.kind == "tls") {
            if (pendingCertificate?.matches(panel.url) != true || failure.matches(panel.url)) pendingCertificate = failure
            return null
        }
        val http = (panel.loadFailure ?: pendingFailure)?.takeIf { it.kind == "http" && it.matches(failure.url) }
        val detail = if (failure.kind == "network" && http != null) http else failure
        pendingFailure = detail
        return if (detail.matches(panel.url)) panel.withFailure(detail) else null
    }

    fun failureAt(panel: BrowserPanelState, url: String, finished: Boolean = false): BrowserPanelState? {
        val certificate = pendingCertificate?.takeIf { it.matches(url) }
        if (certificate != null) pendingCertificate = null
        // A successful commit rules out a canceled certificate challenge as this document's cause of failure.
        val failure = pendingFailure?.takeIf { it.matches(url) } ?: certificate?.takeIf { finished } ?: return null
        if (failure === pendingFailure) pendingFailure = null
        if (departingUrl?.let(failure::matches) == true && !failure.matches(panel.url)) return null
        if (failure.kind == "tls" && panel.snapshot?.url?.let(failure::matches) == true) return null
        return panel.withFailure(failure)
    }

    private fun BrowserPanelState.withFailure(failure: BrowserLoadFailure) = copy(
        url = failure.url, status = BrowserStatus.Failed, loadFailure = failure, snapshot = null, picking = false, selection = null,
    )

    fun accepts(snapshot: BrowserSnapshot): Boolean {
        if (snapshot.documentId == invalidatedId) return false
        if (awaitingCommit && !samePageUrl(snapshot.url, committedUrl)) {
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
        return candidate?.takeIf { samePageUrl(it.url, url) }
    }
}

// 比较页面 URL：归一化纯主机尾部斜杠差异（https://example.com 与 https://example.com/ 视为同页），保留路径/查询/hash 精确性。
internal fun samePageUrl(a: String?, b: String?): Boolean {
    if (a == null || b == null) return false
    if (a == b) return true
    return normalizeComparableUrl(a) == normalizeComparableUrl(b)
}

private fun normalizeComparableUrl(raw: String): String {
    val schemeEnd = raw.indexOf("://")
    if (schemeEnd < 0) return raw
    val rest = raw.substring(schemeEnd + 3)
    val slash = rest.indexOf('/')
    val q = rest.indexOf('?')
    val h = rest.indexOf('#')
    if (slash < 0 && q < 0 && h < 0) return "$raw/"
    return raw
}

internal suspend fun StateFlow<BrowserPanelState?>.awaitBrowserPage(
    owner: BrowserPanelState,
    success: String,
    foreground: () -> Boolean,
): BrowserResult {
    fun belongs(panel: BrowserPanelState?) = panel?.view === owner.view
    withTimeoutOrNull(9_000) {
        first { panel ->
            !belongs(panel) || !foreground() || panel?.manual == true ||
                panel?.loadFailure != null || panel?.snapshot != null
        }
        // 首帧快照刚到达但页面仍在加载（如 SPA 水合或资源拉取未完），短等加载完成再放行，避免首访仅返 1~4 个壳控件。
        val arrived = value
        if (arrived != null && belongs(arrived) && arrived.loadFailure == null && !arrived.manual &&
            arrived.snapshot != null && arrived.progress < 100
        ) {
            withTimeoutOrNull(1_500) {
                first { panel ->
                    !belongs(panel) || !foreground() || panel?.manual == true ||
                        panel?.loadFailure != null || (panel?.snapshot != null && panel.progress >= 100)
                }
            }
        }
    }
    val current = value
    if (!foreground()) return BrowserResult("needs_foreground")
    if (current != null && current.status == BrowserStatus.RendererGone) {
        return BrowserResult("renderer_gone")
    }
    if (current == null || !belongs(current)) return BrowserResult("result_unconfirmed")
    if (current.manual) return BrowserResult("manual_control")
    return when {
        current.loadFailure != null -> current.loadFailure.toResult()
        current.snapshot == null -> BrowserResult("page_loading", url = current.url)
        else -> BrowserResult(success, current.snapshot)
    }
}
