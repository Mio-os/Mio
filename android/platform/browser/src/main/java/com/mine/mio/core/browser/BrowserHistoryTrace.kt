package com.mine.mio.core.browser

import android.webkit.WebView

/** Called on the WebView thread, inside the same operation lock as the traced tool call. */
internal suspend fun BrowserTraceCall.record(
    currentView: () -> WebView?,
    operation: suspend () -> BrowserResult,
): BrowserResult {
    val viewBefore = currentView()
    val before = viewBefore?.historySample()
    val result = operation()
    val viewAfter = currentView()
    val sameView = viewBefore != null && viewBefore === viewAfter
    return result.copy(historyTrace = report(before, viewAfter?.historySample(), sameView, result.status))
}

private fun WebView.historySample(): BrowserHistorySample {
    val history = copyBackForwardList()
    val entries = List(history.size) { index ->
        val item = history.getItemAtIndex(index)
        BrowserHistoryEntry(item.url, item.originalUrl)
    }
    return BrowserHistorySample(
        System.currentTimeMillis(),
        history.currentIndex,
        entries,
        canGoBackOrForward(-1),
        canGoBackOrForward(1),
        url,
    )
}
