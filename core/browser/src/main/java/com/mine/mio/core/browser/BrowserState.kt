package com.mine.mio.core.browser

import android.webkit.WebView
import kotlinx.serialization.json.JsonObject

data class BrowserPanelState(
    val sessionId: String,
    val view: WebView?,
    val url: String,
    val snapshot: BrowserSnapshot? = null,
    val status: BrowserStatus = BrowserStatus.Loading,
    val picking: Boolean = false,
    val numbers: Boolean = false,
    val manual: Boolean = false,
    val selection: BrowserSelection? = null,
    val loadFailure: BrowserLoadFailure? = null,
    val title: String = "",
    val progress: Int = 100,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val desktopMode: Boolean = false,
    val activeTabId: String = "",
    val tabs: List<BrowserTabInfo> = emptyList(),
    val revealSequence: Long = 0L,
)

internal fun BrowserPanelState?.observationResult(document: String?, reply: JsonObject?): BrowserResult {
    this?.loadFailure?.let { return it.toResult() }
    if (reply == null || document == null || this?.snapshot?.documentId != document) {
        return BrowserResult("page_loading", this?.snapshot, url = this?.url)
    }
    return BrowserResult("ready", snapshot, reply.string("text"), url, content = reply)
}
