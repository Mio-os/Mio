package com.mine.minechat.core.browser

import android.webkit.WebView
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal data class BrowserTraceCall(
    val sessionId: String,
    val callId: String?,
    val name: String,
    val arguments: JsonObject,
)

@Serializable
internal data class BrowserHistoryEntry(val url: String?, @SerialName("original_url") val originalUrl: String?)

@Serializable
internal data class BrowserHistorySample(
    @SerialName("timestamp_ms") val timestampMs: Long,
    val index: Int,
    val entries: List<BrowserHistoryEntry>,
    @SerialName("can_go_back") val canGoBack: Boolean,
    @SerialName("can_go_forward") val canGoForward: Boolean,
    @SerialName("webview_url") val webViewUrl: String?,
)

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
    return BrowserHistorySample(System.currentTimeMillis(), history.currentIndex, entries,
        canGoBackOrForward(-1), canGoBackOrForward(1), url)
}

internal fun BrowserTraceCall.report(
    before: BrowserHistorySample?,
    after: BrowserHistorySample?,
    sameView: Boolean,
    status: String,
) = buildJsonObject {
    put("session_id", sessionId)
    callId?.let { put("call_id", it) }
    put("tool", name)
    put("arguments", arguments)
    put("same_view", sameView)
    put("before", Json.encodeToJsonElement(BrowserHistorySample.serializer().nullable, before))
    put("after", Json.encodeToJsonElement(BrowserHistorySample.serializer().nullable, after))
    val action = arguments.string("action")
    if (!sameView || before == null || after == null || before.entries != after.entries ||
        before.index !in before.entries.indices || after.index !in after.entries.indices) return@buildJsonObject
    put("index_delta", after.index - before.index)
    if (status != "navigation_observed") return@buildJsonObject
    val crossed = when {
        action == "back" && after.index < before.index -> before.index - 1 downTo after.index + 1
        action == "forward" && after.index > before.index -> before.index + 1 until after.index
        else -> return@buildJsonObject
    }
    putJsonArray("skipped_indices") { crossed.forEach { add(it) } }
}
