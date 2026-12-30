package com.mine.mio.core.browser

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.annotation.RequiresFeature
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.net.URI
import java.security.SecureRandom
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** 宿主注入的网页标注徽章主题参数（纯字符串/数值，保持 `:platform:browser` 零 `:client:*` 依赖）。 */
data class BrowserOverlayTheme(
    val bgCss: String,
    val selectedBgCss: String,
    val fgCss: String,
    val borderCss: String,
    val radiusCss: String,
)

internal class BrowserBridge(
    private val onSnapshot: (BrowserSnapshot) -> Unit,
    private val onPicked: (String, Int) -> Unit,
    private val canDispatchFrameAction: () -> Boolean,
) {
    internal enum class Mode {
        ISOLATED_WORLD,
        COMPAT_MAIN_WORLD,
    }

    private data class Channel(val id: String, val sender: Any)

    private class CompatSender(
        val token: String,
        val recvSlot: String,
    )

    internal var mode: Mode = Mode.ISOLATED_WORLD
        private set

    private var channel: Channel? = null
    private val replies = mutableMapOf<Int, CompletableDeferred<JsonObject?>>()
    private val frames = BrowserFrameRelay<Any>(
        actionPending = { id -> replies[id]?.isActive == true && canDispatchFrameAction() },
        send = { target, data -> sendVia(target, data) },
    )
    private var nextRequest = 0
    private val retiredChannels = mutableSetOf<String>()
    private var closed = false

    private var boundView: WebView? = null
    private var compatHostInstalled = false
    internal var compatToken: String = ""
        private set
    internal var compatInstallMarker: String = ""
        private set
    internal var compatRecvSlot: String = ""
        private set
    private var previousCompatRecvSlot: String = ""
    private var compatSender: CompatSender? = null
    private var compatEvaluate: ((String) -> Unit)? = null
    private var compatCurrentUrl: (() -> String?)? = null

    @RequiresFeature(
        name = WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD,
        enforcement = "androidx.webkit.WebViewFeature#isFeatureSupported",
    )
    fun installIsolated(view: WebView) {
        mode = Mode.ISOLATED_WORLD
        boundView = view
        val world = WebViewCompat.getExecutionWorld(view, "MioBrowser")
        val origins = setOf("*")
        WebViewCompat.addWebMessageListener(view, "mineBrowser", origins, world) { _, message, origin, main, proxy ->
            if (origin.scheme == "http" || origin.scheme == "https") {
                message.data?.let { receive(it, main, proxy, origin.toString()) }
            }
        }
        val script = BrowserScriptBundle.loadCoreScript()
        WebViewCompat.addJavaScriptOnEvent(view, script, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, origins, world)
    }

    // 兼容 Android WebView <121（无 JS_INJECTION_IN_FRAME_AND_WORLD 隔离世界）：
    // 使用 addJavascriptInterface + evaluateJavascript 主世界桥，按导航轮换 token 与接收槽位，严格校验 http(s) 源并即时清理全局挂载。
    @SuppressLint("JavascriptInterface")
    fun installCompat(view: WebView) {
        mode = Mode.COMPAT_MAIN_WORLD
        boundView = view
        compatEvaluate = { js -> view.evaluateJavascript(js, null) }
        compatCurrentUrl = { view.url }
        rotateCompatSession()
        view.addJavascriptInterface(CompatJsReceiver(), COMPAT_JS_INTERFACE)
        compatHostInstalled = true
    }

    internal fun installCompatForTest(
        currentUrl: () -> String?,
        evaluate: (String) -> Unit,
    ) {
        mode = Mode.COMPAT_MAIN_WORLD
        boundView = null
        compatEvaluate = evaluate
        compatCurrentUrl = currentUrl
        rotateCompatSession()
    }

    private inner class CompatJsReceiver {
        @JavascriptInterface
        fun post(token: String?, raw: String?) {
            if (closed || token.isNullOrEmpty() || raw.isNullOrEmpty()) return
            val view = boundView ?: return
            view.post {
                receiveCompatOnMainThread(token, raw, view.url)
            }
        }
    }

    internal fun receiveCompatOnMainThread(token: String, raw: String, pageUrl: String?): Boolean {
        if (closed || mode != Mode.COMPAT_MAIN_WORLD) return false
        if (token.isEmpty() || token != compatToken) return false
        val origin = extractHttpOrigin(pageUrl) ?: return false
        val sender = compatSender ?: return false
        receive(raw, main = true, sender = sender, origin = origin)
        return true
    }

    internal fun injectCompatIfNeeded(url: String?): Boolean {
        if (closed || mode != Mode.COMPAT_MAIN_WORLD) return false
        val targetUrl = url?.takeIf { it.isNotBlank() } ?: compatCurrentUrl?.invoke()
        if (extractHttpOrigin(targetUrl) == null) return false
        val liveUrl = compatCurrentUrl?.invoke()
        if (!liveUrl.isNullOrBlank() && extractHttpOrigin(liveUrl) == null) return false
        val token = compatToken
        val marker = compatInstallMarker
        val recvSlot = compatRecvSlot
        if (token.isEmpty() || marker.isEmpty() || recvSlot.isEmpty()) return false
        val script = buildCompatInjectionScript(
            token = token,
            recvSlot = recvSlot,
            previousRecvSlot = previousCompatRecvSlot,
            coreScript = BrowserScriptBundle.loadCoreScript(),
            installMarker = marker,
        )
        previousCompatRecvSlot = ""
        compatEvaluate?.invoke(script)
        return true
    }

    fun onNavigationRequested() {
        if (mode == Mode.COMPAT_MAIN_WORLD) {
            reset()
        }
    }

    private fun receive(raw: String, main: Boolean, sender: Any, origin: String) {
        if (closed) return
        val message = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val channelId = message.string("channelId") ?: return
        if (channelId in retiredChannels) return
        val event = message.string("event") ?: return
        if (frames.handle(event, channelId, sender, message, origin) || !main) return
        val id = message.string("documentId") ?: return
        val current = channel
        if (current != null && (current.id != channelId || current.sender !== sender)) return
        when (event) {
            "snapshot" -> {
                val snapshot = runCatching { parser.decodeFromJsonElement(BrowserSnapshot.serializer(), message) }.getOrNull() ?: return
                if (current == null) channel = Channel(channelId, sender)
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

    private fun sendVia(target: Any, data: String) {
        if (closed) return
        when (target) {
            is JavaScriptReplyProxy -> target.postMessage(data)
            is CompatSender -> {
                if (mode != Mode.COMPAT_MAIN_WORLD) return
                if (target.token != compatToken || target.recvSlot != compatRecvSlot) return
                if (extractHttpOrigin(compatCurrentUrl?.invoke()) == null) return
                compatEvaluate?.invoke(buildCompatDeliverScript(target.token, target.recvSlot, data))
            }
        }
    }

    suspend fun request(command: JsonObject): JsonObject? {
        val current = channel ?: return null
        val id = ++nextRequest
        val reply = CompletableDeferred<JsonObject?>()
        replies[id] = reply
        try {
            sendVia(
                current.sender,
                buildJsonObject {
                    command.forEach { (key, value) -> put(key, value) }
                    put("request", id)
                }.toString(),
            )
            return withTimeoutOrNull(1800) { reply.await() }
        } finally {
            replies.remove(id)
        }
    }

    fun display(state: BrowserPanelState, id: Int? = null, overlayTheme: BrowserOverlayTheme? = null) {
        val current = channel ?: return
        val documentId = state.snapshot?.documentId ?: return
        sendVia(
            current.sender,
            buildJsonObject {
                put("op", "display")
                put("picking", state.picking)
                put("manual", state.manual)
                put("numbers", state.numbers && !state.manual)
                put("documentId", documentId)
                id?.let { put("id", it) }
                overlayTheme?.let { t ->
                    put(
                        "theme",
                        buildJsonObject {
                            put("bg", t.bgCss)
                            put("selectedBg", t.selectedBgCss)
                            put("fg", t.fgCss)
                            put("border", t.borderCss)
                            put("radius", t.radiusCss)
                        },
                    )
                }
            }.toString(),
        )
    }

    fun updateOverlayTheme(overlayTheme: BrowserOverlayTheme) {
        val current = channel ?: return
        sendVia(
            current.sender,
            buildJsonObject {
                put("op", "theme")
                put(
                    "theme",
                    buildJsonObject {
                        put("bg", overlayTheme.bgCss)
                        put("selectedBg", overlayTheme.selectedBgCss)
                        put("fg", overlayTheme.fgCss)
                        put("border", overlayTheme.borderCss)
                        put("radius", overlayTheme.radiusCss)
                    },
                )
            }.toString(),
        )
    }

    fun reindex(documentId: String) {
        val current = channel ?: return
        sendVia(
            current.sender,
            buildJsonObject {
                put("op", "reindex")
                put("documentId", documentId)
            }.toString(),
        )
    }

    // onPageFinished 兜底触发：若纯文本页（如 raw.githubusercontent.com）错过初始快照，主动催采一次。
    fun requestSnapshot() {
        val target = channel?.sender ?: compatSender?.takeIf { mode == Mode.COMPAT_MAIN_WORLD } ?: return
        sendVia(
            target,
            buildJsonObject {
                put("op", "snapshot")
            }.toString(),
        )
    }

    fun reset() {
        channel?.let { retiredChannels.add(it.id) }
        channel = null
        frames.clear()
        replies.values.forEach { it.complete(null) }
        replies.clear()
        if (mode == Mode.COMPAT_MAIN_WORLD) {
            rotateCompatSession()
        }
    }

    fun close() {
        closed = true
        val view = boundView
        val lastRecv = compatRecvSlot
        val installedHost = compatHostInstalled
        val evalFn = compatEvaluate
        reset()
        compatHostInstalled = false
        if (mode == Mode.COMPAT_MAIN_WORLD) {
            if (lastRecv.isNotEmpty()) {
                runCatching {
                    evalFn?.invoke(
                        "(function(){try{delete globalThis[${jsStringLiteral(lastRecv)}];delete globalThis.__mioCompatInstalled;}catch(_){}})()",
                    )
                }.getOrNull()
            }
            if (installedHost && view != null) {
                runCatching { view.removeJavascriptInterface(COMPAT_JS_INTERFACE) }.getOrNull()
            }
        }
        compatEvaluate = null
        compatCurrentUrl = null
        boundView = null
    }

    private fun rotateCompatSession() {
        if (compatRecvSlot.isNotEmpty()) {
            previousCompatRecvSlot = compatRecvSlot
        }
        compatToken = "t_${randomHex(16)}"
        compatInstallMarker = "m_${randomHex(8)}"
        compatRecvSlot = "__mioCompatRecv_${randomHex(12)}"
        compatSender = CompatSender(compatToken, compatRecvSlot)
    }

    internal companion object {
        const val COMPAT_JS_INTERFACE = "__mioCompatHost"
        private val parser = Json { ignoreUnknownKeys = true }
        private val random = SecureRandom()

        private fun randomHex(byteCount: Int): String {
            val bytes = ByteArray(byteCount)
            random.nextBytes(bytes)
            val sb = StringBuilder(byteCount * 2)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                sb.append("0123456789abcdef"[v ushr 4])
                sb.append("0123456789abcdef"[v and 0x0F])
            }
            return sb.toString()
        }

        internal fun extractHttpOrigin(rawUrl: String?): String? {
            val trimmed = rawUrl?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val schemeEnd = trimmed.indexOf("://")
            if (schemeEnd <= 0) return null
            val scheme = trimmed.substring(0, schemeEnd).lowercase()
            if (scheme != "http" && scheme != "https") return null
            val afterScheme = trimmed.substring(schemeEnd + 3)
            val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '?', '#')).let {
                if (it < 0) afterScheme.length else it
            }
            val authority = afterScheme.substring(0, authorityEnd)
            if (authority.isEmpty() || authority.contains('@') || authority.any(Char::isWhitespace)) return null
            val uri = runCatching { URI("$scheme://$authority") }.getOrNull() ?: return null
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
            val port = if (uri.port > 0) ":${uri.port}" else ""
            return "$scheme://$host$port"
        }

        internal fun buildCompatInjectionScript(
            token: String,
            recvSlot: String,
            previousRecvSlot: String = "",
            coreScript: String,
            installMarker: String = "m_${randomHex(8)}",
        ): String {
            val tokLit = jsStringLiteral(token)
            val markerLit = jsStringLiteral(installMarker)
            val slotLit = jsStringLiteral(recvSlot)
            val prevLit = jsStringLiteral(previousRecvSlot)
            val hostLit = jsStringLiteral(COMPAT_JS_INTERFACE)
            return """
                (function(){
                  var token = $tokLit;
                  var marker = $markerLit;
                  var recvSlot = $slotLit;
                  var prevSlot = $prevLit;
                  if (globalThis.__mioCompatInstalled === marker || typeof globalThis[recvSlot] === 'function') return;
                  var host = globalThis[$hostLit];
                  if (!host || typeof host.post !== 'function') return;
                  if (prevSlot && prevSlot !== recvSlot) {
                    try { delete globalThis[prevSlot]; } catch (_) {}
                  }
                  try {
                    Object.defineProperty(globalThis, '__mioCompatInstalled', {
                      value: marker,
                      writable: false,
                      enumerable: false,
                      configurable: false
                    });
                  } catch (_) {}
                  var hasPrevBridge = Object.prototype.hasOwnProperty.call(globalThis, 'mineBrowser');
                  var prevBridge = globalThis.mineBrowser;
                  var hasPrevContent = Object.prototype.hasOwnProperty.call(globalThis, 'mineBrowserContent');
                  var prevContent = globalThis.mineBrowserContent;
                  var recvFn = null;
                  var bridge = {
                    onmessage: null,
                    postMessage: function(data) {
                      if (!recvFn || globalThis[recvSlot] !== recvFn) return;
                      try { host.post(token, String(data)); } catch (_) {}
                    }
                  };
                  recvFn = function(expectedToken, data) {
                    if (expectedToken !== token || globalThis[recvSlot] !== recvFn) return;
                    if (typeof bridge.onmessage === 'function') {
                      bridge.onmessage({ data: data });
                    }
                  };
                  try {
                    Object.defineProperty(globalThis, recvSlot, {
                      value: recvFn,
                      writable: false,
                      enumerable: false,
                      configurable: false
                    });
                  } catch (_) {
                    return;
                  }
                  globalThis.mineBrowser = bridge;
                  try {
                    $coreScript
                  } finally {
                    if (hasPrevBridge) {
                      globalThis.mineBrowser = prevBridge;
                    } else {
                      try { delete globalThis.mineBrowser; } catch (_) { globalThis.mineBrowser = undefined; }
                    }
                    if (hasPrevContent) {
                      globalThis.mineBrowserContent = prevContent;
                    } else {
                      try { delete globalThis.mineBrowserContent; } catch (_) { globalThis.mineBrowserContent = undefined; }
                    }
                  }
                })();
            """.trimIndent()
        }

        internal fun buildCompatDeliverScript(token: String, recvSlot: String, payload: String): String {
            val tokLit = jsStringLiteral(token)
            val slotLit = jsStringLiteral(recvSlot)
            val payLit = jsStringLiteral(payload)
            return "(function(){var fn=globalThis[$slotLit];if(typeof fn==='function'){fn($tokLit,$payLit);}})()"
        }
    }
}
