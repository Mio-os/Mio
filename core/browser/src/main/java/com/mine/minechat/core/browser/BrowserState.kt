package com.mine.minechat.core.browser

import android.webkit.WebView
import kotlinx.serialization.Serializable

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
            .filter { kind.isEmpty() || it.kind == kind }
            .filter { it.region.contains(region, ignoreCase = true) }
            .filter { it.name.contains(query, ignoreCase = true) || it.region.contains(query, ignoreCase = true) || it.id.toString() == query }
            .sortedBy { it.visibility != "visible" }

    fun reference(id: Int): String = "$documentId:$id"
}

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
)

data class BrowserSelection(val reference: String, val sequence: Long)

enum class BrowserStatus { Loading, Ready, Working, NeedsVisiblePage, Manual, Unavailable, Failed, RendererGone }
