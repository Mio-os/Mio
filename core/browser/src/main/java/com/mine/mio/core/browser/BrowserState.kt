package com.mine.mio.core.browser

import android.webkit.WebView
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class BrowserElement(
    val id: Int,
    val kind: String,
    val name: String,
    val region: String,
    val visibility: String,
    val disabled: Boolean,
    val manual: Boolean,
    val checked: Boolean? = null,
    val indeterminate: Boolean = false,
    val toggleType: String? = null,
    val frameOrigin: String? = null,
)

@Serializable
data class BrowserSnapshot(
    val documentId: String,
    val url: String,
    val title: String,
    val elements: List<BrowserElement>,
    val revision: Int,
) {
    fun filtered(query: String = "", kind: String = "", region: String = "", loaded: Boolean = false) =
        elements.asSequence()
            .filter { loaded || it.visibility != "offscreen" }
            .filter { kind.isEmpty() || it.kind == kind || it.toggleType == kind }
            .filter { it.matchesRegion(region) }
            .filter { it.name.contains(query, ignoreCase = true) || it.matchesRegion(query) || it.id.toString() == query }
            .sortedBy { it.visibility != "visible" }

    fun reference(id: Int): String = "$documentId:$id"
}

private fun BrowserElement.matchesRegion(value: String) =
    region.contains(value, ignoreCase = true) || frameOrigin?.contains(value, ignoreCase = true) == true

data class BrowserTabInfo(
    val id: String,
    val url: String,
    val title: String = "",
    val progress: Int = 100,
    val status: BrowserStatus = BrowserStatus.Ready,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val desktopMode: Boolean = false,
)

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

data class BrowserSelection(val reference: String, val sequence: Long)

enum class BrowserStatus { Loading, Ready, Working, NeedsVisiblePage, Manual, Unavailable, Failed, RendererGone }

internal data class BrowserFormVerification(
    val verified: Boolean,
    val selectedValue: String?,
    val selectedLabel: String?,
) {
    val status get() = if (verified) "form_value_confirmed" else "result_unconfirmed"
}

internal fun JsonObject.formVerification(): BrowserFormVerification? {
    val form = get("form") as? JsonObject ?: return null
    val verified = form.boolean("verified") ?: return null
    return BrowserFormVerification(verified, form.string("selectedValue"), form.string("selectedLabel"))
}

internal data class BrowserResult(
    val status: String,
    val snapshot: BrowserSnapshot? = null,
    val text: String? = null,
    val url: String? = null,
    val form: BrowserFormVerification? = null,
    val content: JsonObject? = null,
    val loadFailure: BrowserLoadFailure? = null,
    val historyTrace: JsonObject? = null,
    val scroll: JsonObject? = null,
)

internal fun BrowserResult.withScrollMeasurement(source: BrowserSnapshot, receipt: JsonObject?): BrowserResult {
    if (source.documentId != receipt?.string("scrollDocument") || source.documentId != snapshot?.documentId) return this
    return copy(scroll = receipt["scroll_result"] as? JsonObject)
}

internal fun BrowserPanelState?.observationResult(document: String?, reply: JsonObject?): BrowserResult {
    this?.loadFailure?.let { return it.toResult() }
    if (reply == null || document == null || this?.snapshot?.documentId != document) {
        return BrowserResult("page_loading", this?.snapshot, url = this?.url)
    }
    return BrowserResult("ready", snapshot, reply.string("text"), url, content = reply)
}
