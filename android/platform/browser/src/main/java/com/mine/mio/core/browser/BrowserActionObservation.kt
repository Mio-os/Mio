package com.mine.mio.core.browser

import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal data class BrowserActionPage(
    val panel: BrowserPanelState?,
    val navigation: Long,
    val finishedUrl: String?,
    val requestsSinceAction: Long = 0,
    val departingDocument: String? = null,
    val departingUrl: String? = null,
)

internal class BrowserNavigationProgress {
    var generation = 0L
        private set
    var requests = 0L
        private set
    private var requestedFrom: String? = null
    private var requestedFromUrl: String? = null
    private var firstCommit: String? = null
    private var currentCommit: String? = null
    private var finished = false

    fun requested(document: String?, url: String?) {
        requests++
        requestedFrom = document
        requestedFromUrl = url
    }

    fun started() {
        generation++
        requestedFrom = null
        requestedFromUrl = null
        firstCommit = null
        currentCommit = null
        finished = false
    }

    fun committed(url: String) {
        if (firstCommit == null) firstCommit = url
        currentCommit = url
    }

    fun finished(url: String, viewUrl: String?) {
        if (viewUrl == null) return
        // A same-document history change can update the live URL before the underlying page finishes.
        if (url == viewUrl || (url == firstCommit && currentCommit == viewUrl)) {
            currentCommit = viewUrl
            finished = true
        }
    }

    fun sample(panel: BrowserPanelState?, initialRequests: Long) = BrowserActionPage(
        panel, generation, currentCommit.takeIf { finished }, requests - initialRequests,
        requestedFrom.takeIf { requests != initialRequests },
        requestedFromUrl.takeIf { requests != initialRequests && requestedFrom == null },
    )
}

private const val ActionObservationMs = 550L
private const val NavigationTimeoutMs = 9_000L
private const val NavigationSettleMs = 220L

/** A mutation of the departing page cannot acknowledge a click that is navigating the main frame. */
internal suspend fun observeBrowserAction(
    previous: BrowserSnapshot,
    startNavigation: Long,
    dispatched: Boolean,
    click: Boolean,
    expectsNavigation: Boolean,
    sample: () -> BrowserActionPage,
    readText: suspend () -> String?,
    now: () -> Long = SystemClock::uptimeMillis,
    measuredScroll: Boolean = false,
): BrowserResult {
    val start = now()
    val deadline = start + NavigationTimeoutMs
    var landing: BrowserSnapshot? = null
    var landingNavigation = startNavigation
    var landingRequest = 0L
    var landingSince = start
    while (true) {
        val state = sample()
        val panel = state.panel ?: return BrowserResult("result_unconfirmed")
        panel.loadFailure?.let { return it.toResult() }
        val snapshot = panel.snapshot
        val nativeNavigation = state.navigation != startNavigation
        val newPage = snapshot != null && (snapshot.documentId != previous.documentId || snapshot.url != previous.url)
        // Native full loads must finish at the URL of the accepted snapshot. SPA history has no page-finished event.
        val candidate = snapshot?.takeIf {
            newPage && state.departingDocument != it.documentId && state.departingUrl != it.url &&
                (!nativeNavigation || state.finishedUrl == it.url)
        }
        val time = now()
        if (landing?.documentId != candidate?.documentId || landing?.url != candidate?.url ||
            landingNavigation != state.navigation || landingRequest != state.requestsSinceAction) {
            landing = candidate
            landingNavigation = state.navigation
            landingRequest = state.requestsSinceAction
            landingSince = time
        }
        val pending = nativeNavigation || expectsNavigation || newPage || state.requestsSinceAction > 0
        val changed = snapshot != null && (snapshot.elements != previous.elements || snapshot.revision != previous.revision)
        val status = when {
            candidate != null && (!click || time - landingSince >= NavigationSettleMs) -> "navigation_observed"
            !pending && (time - start >= ActionObservationMs || !click && (changed || measuredScroll)) -> when {
                changed -> "page_changed"
                dispatched -> "dispatched"
                else -> "result_unconfirmed"
            }
            time >= deadline -> return BrowserResult(if (nativeNavigation || newPage) "page_loading" else "result_unconfirmed")
            else -> null
        }
        if (status != null) {
            val text = if (status == "navigation_observed" || status == "page_changed") {
                withTimeoutOrNull((deadline - time).coerceAtLeast(1)) { readText() }
            } else null
            val after = sample()
            if (after.panel == null) return BrowserResult("result_unconfirmed")
            after.panel.loadFailure?.let { return it.toResult() }
            if (after.navigation == state.navigation && after.requestsSinceAction == state.requestsSinceAction &&
                after.panel.snapshot?.documentId == snapshot?.documentId &&
                after.panel.snapshot?.url == snapshot?.url) {
                return BrowserResult(status, after.panel.snapshot, text)
            }
        }
        delay(55)
    }
}

internal fun BrowserResult.withClickText(evidence: BrowserResult?): BrowserResult {
    val snap = snapshot
    if (evidence == null || snap == null) return this
    val matched = evidence.status == "expected_text_observed" && evidence.snapshot?.documentId == snap.documentId
    return copy(
        status = if (matched) evidence.status else "result_unconfirmed",
        text = if (matched) evidence.text else text,
    )
}
