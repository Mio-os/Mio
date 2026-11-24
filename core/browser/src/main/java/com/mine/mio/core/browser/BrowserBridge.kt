package com.mine.mio.core.browser

import android.webkit.WebView
import androidx.annotation.RequiresFeature
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal class BrowserBridge(
    private val onSnapshot: (BrowserSnapshot) -> Unit,
    private val onPicked: (String, Int) -> Unit,
    private val canDispatchFrameAction: () -> Boolean,
) {
    private data class Channel(val id: String, val proxy: JavaScriptReplyProxy)
    private var channel: Channel? = null
    private val replies = mutableMapOf<Int, CompletableDeferred<JsonObject?>>()
    private val frames = BrowserFrameRelay<JavaScriptReplyProxy>(
        actionPending = { id -> replies[id]?.isActive == true && canDispatchFrameAction() },
        send = { proxy, data -> proxy.postMessage(data) },
    )
    private var nextRequest = 0
    private val retiredChannels = mutableSetOf<String>()
    private var closed = false

    @RequiresFeature(
        name = WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD,
        enforcement = "androidx.webkit.WebViewFeature#isFeatureSupported",
    )
    fun install(view: WebView) {
        val world = WebViewCompat.getExecutionWorld(view, "MioBrowser")
        val origins = setOf("*")
        WebViewCompat.addWebMessageListener(view, "mineBrowser", origins, world) { _, message, origin, main, proxy ->
            if (origin.scheme == "http" || origin.scheme == "https") {
                message.data?.let { receive(it, main, proxy, origin.toString()) }
            }
        }
        val script = listOf("browser-frames.js", "browser-content.js", "browser-use.js").joinToString("\n") { asset ->
            view.context.assets.open(asset).bufferedReader().use { it.readText() }
        }
        WebViewCompat.addJavaScriptOnEvent(view, script, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, origins, world)
    }

    private fun receive(raw: String, main: Boolean, proxy: JavaScriptReplyProxy, origin: String) {
        if (closed) return
        val message = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val channelId = message.string("channelId") ?: return
        if (channelId in retiredChannels) return
        val event = message.string("event") ?: return
        if (frames.handle(event, channelId, proxy, message, origin) || !main) return
        val id = message.string("documentId") ?: return
        val current = channel
        if (current != null && (current.id != channelId || current.proxy !== proxy)) return
        when (event) {
            "snapshot" -> {
                val snapshot = runCatching { parser.decodeFromJsonElement(BrowserSnapshot.serializer(), message) }.getOrNull() ?: return
                if (current == null) channel = Channel(channelId, proxy)
                onSnapshot(snapshot)
            }
            "reply" -> if (current != null) {
                val request = message["request"]?.jsonPrimitive?.intOrNull ?: return
                replies[request]?.complete(message["result"]?.jsonObject)
            }
            "picked" -> if (current != null) {
                message["id"]?.jsonPrimitive?.intOrNull?.let { onPicked(id, it) }
            }
        }
    }

    suspend fun request(command: JsonObject): JsonObject? {
        val current = channel ?: return null
        val id = ++nextRequest
        val reply = CompletableDeferred<JsonObject?>()
        replies[id] = reply
        try {
            current.proxy.postMessage(buildJsonObject {
                command.forEach { (key, value) -> put(key, value) }
                put("request", id)
            }.toString())
            return withTimeoutOrNull(1800) { reply.await() }
        } finally {
            replies.remove(id)
        }
    }

    fun display(state: BrowserPanelState, id: Int? = null) {
        val current = channel ?: return
        val documentId = state.snapshot?.documentId ?: return
        current.proxy.postMessage(buildJsonObject {
            put("op", "display")
            put("picking", state.picking)
            put("manual", state.manual)
            put("numbers", state.numbers && !state.manual)
            put("documentId", documentId)
            id?.let { put("id", it) }
        }.toString())
    }

    fun reindex(documentId: String) {
        channel?.proxy?.postMessage(buildJsonObject {
            put("op", "reindex")
            put("documentId", documentId)
        }.toString())
    }

    // onPageFinished 兜底触发：若纯文本页（如 raw.githubusercontent.com）错过初始快照，主动催采一次。
    fun requestSnapshot() {
        channel?.proxy?.postMessage(buildJsonObject {
            put("op", "snapshot")
        }.toString())
    }

    fun reset() {
        channel?.let { retiredChannels.add(it.id) }
        channel = null
        frames.clear()
        replies.values.forEach { it.complete(null) }
        replies.clear()
    }

    fun close() {
        closed = true
        reset()
    }

    private companion object {
        val parser = Json { ignoreUnknownKeys = true }
    }
}

internal fun JsonObject.string(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.boolean(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.booleanOrNull
