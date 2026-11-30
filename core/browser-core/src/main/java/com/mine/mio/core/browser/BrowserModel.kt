package com.mine.mio.core.browser

import com.mine.mio.core.tools.local.webgrab.WebGrabTextFormat
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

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

data class BrowserSelection(val reference: String, val sequence: Long)

enum class BrowserStatus { Loading, Ready, Working, NeedsVisiblePage, Manual, Unavailable, Failed, RendererGone }

/** 主框架加载失败详情（WebView 与 CDP 通用）。 */
data class BrowserLoadFailure(
    val kind: String,
    val code: Int,
    val description: String,
    val url: String,
) {
    fun toResult() = BrowserResult("load_failed", url = url, loadFailure = this)

    fun matches(address: String) = url.substringBefore('#') == address.substringBefore('#')

    companion object {
        fun http(url: String, status: Int, reason: String?): BrowserLoadFailure {
            val description = reason?.takeIf { it.isNotBlank() } ?: when (status) {
                400 -> "Bad Request"
                401 -> "Unauthorized"
                403 -> "Forbidden"
                404 -> "Not Found"
                408 -> "Request Timeout"
                429 -> "Too Many Requests"
                500 -> "Internal Server Error"
                502 -> "Bad Gateway"
                503 -> "Service Unavailable"
                504 -> "Gateway Timeout"
                else -> "HTTP $status"
            }
            return BrowserLoadFailure("http", status, description, url)
        }

        fun network(url: String, code: Int, description: CharSequence? = null): BrowserLoadFailure {
            val reason = description?.toString()?.takeIf { it.isNotBlank() } ?: when (code) {
                -2 -> "Host name lookup failed"
                -6 -> "Connection failed"
                -7 -> "Network I/O error"
                -8 -> "Connection timed out"
                -9 -> "Too many redirects"
                -11 -> "TLS handshake failed"
                else -> "WebView network error $code"
            }
            return BrowserLoadFailure("network", code, reason, url)
        }

        fun tls(url: String, code: Int, description: String? = null): BrowserLoadFailure {
            val reason = description?.takeIf { it.isNotBlank() } ?: when (code) {
                0 -> "Certificate is not yet valid"
                1 -> "Certificate has expired"
                2 -> "Certificate hostname mismatch"
                3 -> "Certificate authority is not trusted"
                4 -> "Certificate date is invalid"
                else -> "Invalid TLS certificate"
            }
            return BrowserLoadFailure("tls", code, reason, url)
        }
    }
}

data class BrowserFormVerification(
    val verified: Boolean,
    val selectedValue: String?,
    val selectedLabel: String?,
) {
    val status get() = if (verified) "form_value_confirmed" else "result_unconfirmed"
}

fun JsonObject.formVerification(): BrowserFormVerification? {
    val form = get("form") as? JsonObject ?: return null
    val verified = form.boolean("verified") ?: return null
    return BrowserFormVerification(verified, form.string("selectedValue"), form.string("selectedLabel"))
}

data class BrowserResult(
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

fun BrowserResult.withScrollMeasurement(source: BrowserSnapshot, receipt: JsonObject?): BrowserResult {
    if (source.documentId != receipt?.string("scrollDocument") || source.documentId != snapshot?.documentId) return this
    return copy(scroll = receipt["scroll_result"] as? JsonObject)
}

enum class BrowserHistoryAction(val wireName: String, val offset: Int) {
    Back("back", -1),
    Forward("forward", 1),
    Reload("reload", 0),
}

data class BrowserTraceCall(
    val sessionId: String,
    val callId: String?,
    val name: String,
    val arguments: JsonObject,
) {
    fun report(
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
            before.index !in before.entries.indices || after.index !in after.entries.indices
        ) return@buildJsonObject
        put("index_delta", after.index - before.index)
        if (status != "navigation_observed") return@buildJsonObject
        val crossed = when {
            action == "back" && after.index < before.index -> before.index - 1 downTo after.index + 1
            action == "forward" && after.index > before.index -> before.index + 1 until after.index
            else -> return@buildJsonObject
        }
        putJsonArray("skipped_indices") { crossed.forEach { add(it) } }
    }
}

@Serializable
data class BrowserHistoryEntry(
    val url: String?,
    @SerialName("original_url") val originalUrl: String?,
)

@Serializable
data class BrowserHistorySample(
    @SerialName("timestamp_ms") val timestampMs: Long,
    val index: Int,
    val entries: List<BrowserHistoryEntry>,
    @SerialName("can_go_back") val canGoBack: Boolean,
    @SerialName("can_go_forward") val canGoForward: Boolean,
    @SerialName("webview_url") val webViewUrl: String?,
)

data class BrowserReadRequest(
    val format: WebGrabTextFormat,
    val selector: String?,
    val slice: String?,
    val script: String?,
    val maxChars: Int,
)

sealed interface BrowserReadOutcome {
    data class Ok(
        val text: String,
        val totalChars: Int,
        val truncated: Boolean,
        val selectorFallback: Boolean = false,
    ) : BrowserReadOutcome

    data class Fail(val status: String, val reason: String) : BrowserReadOutcome
}

data class BrowserEvalOutcome(
    val status: String,
    val resultJson: String? = null,
    val error: String? = null,
    val truncated: Boolean = false,
)
