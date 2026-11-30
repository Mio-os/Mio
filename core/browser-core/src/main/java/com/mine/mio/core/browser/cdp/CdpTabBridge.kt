package com.mine.mio.core.browser.cdp

import com.mine.mio.core.browser.BrowserFrameRelay
import com.mine.mio.core.browser.BrowserLoadFailure
import com.mine.mio.core.browser.BrowserScriptBundle
import com.mine.mio.core.browser.BrowserSnapshot
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.browser.boolean
import com.mine.mio.core.browser.intValue
import com.mine.mio.core.browser.jsStringLiteral
import com.mine.mio.core.browser.string
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal data class CdpContextHandle(
    val sessionId: String,
    val contextId: Int,
    val frameId: String,
    val origin: String,
    val isMainFrame: Boolean,
)

/**
 * 单标签页 CDP 隔离世界桥接器：
 * 通过 `Runtime.addBinding(__mioCdpSend, "MioBrowser")` + `Page.addScriptToEvaluateOnNewDocument(..., "MioBrowser")`
 * 原样承载 `browser-frames.js` / `browser-content.js` / `browser-use.js`，支持主文档与跨源 OOPIF iframe。
 */
internal class CdpTabBridge(
    val id: String,
    val targetId: String,
    val rootSessionId: String,
    val connection: CdpConnection,
    desktopMode: Boolean = true,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val eventJob: Job
    private val nextRequestId = AtomicInteger(0)
    private val replies = ConcurrentHashMap<Int, CompletableDeferred<JsonObject?>>()
    private val contexts = ConcurrentHashMap<String, CdpContextHandle>()
    private val childSessions = ConcurrentHashMap.newKeySet<String>()
    private val retiredChannels = ConcurrentHashMap.newKeySet<String>()
    private val mainFrameId = MutableStateFlow("")

    @Volatile private var mainChannelId: String? = null
    @Volatile private var mainContext: CdpContextHandle? = null
    @Volatile var url: String = ""
    @Volatile var title: String = ""
    @Volatile var desktopMode: Boolean = desktopMode
    @Volatile var viewportWidth: Int = if (desktopMode) 1280 else 412
    @Volatile var viewportHeight: Int = if (desktopMode) 800 else 915
    @Volatile var status: BrowserStatus = BrowserStatus.Ready
    @Volatile var loadProgress: Int = 100
    @Volatile var snapshot: BrowserSnapshot? = null
    @Volatile var loadFailure: BrowserLoadFailure? = null
    @Volatile var navigationGeneration: Long = 0L
    @Volatile var finishedUrl: String? = null
    @Volatile var mainRequestId: String? = null

    val snapshotSignal = MutableStateFlow(0L)

    private val frameRelay = BrowserFrameRelay<CdpContextHandle>(
        actionPending = { reqId -> replies[reqId]?.isActive == true },
        send = { handle, data ->
            scope.launch { deliverToContext(handle, data) }
        },
    )

    init {
        eventJob = scope.launch {
            connection.events.collect { event ->
                val sid = event.sessionId ?: return@collect
                if (sid != rootSessionId && sid !in childSessions) return@collect
                handleEvent(sid, event.method, event.params)
            }
        }
    }

    suspend fun initialize(userAgent: String) {
        val frameTree = connection.send("Page.getFrameTree", sessionId = rootSessionId)
        val rootFrame = (frameTree["frameTree"] as? JsonObject)?.get("frame") as? JsonObject
        mainFrameId.value = rootFrame?.string("id").orEmpty()
        installSession(rootSessionId, isRoot = true)
        applyEmulation(desktopMode, userAgent)
    }

    suspend fun applyEmulation(desktop: Boolean, baseUa: String) {
        desktopMode = desktop
        viewportWidth = if (desktop) 1280 else 412
        viewportHeight = if (desktop) 800 else 915
        connection.send(
            "Emulation.setDeviceMetricsOverride",
            buildJsonObject {
                put("width", viewportWidth)
                put("height", viewportHeight)
                put("deviceScaleFactor", if (desktop) 1 else 2)
                put("mobile", !desktop)
            },
            sessionId = rootSessionId,
        )
        val ua = CdpBrowserHelpers.resolveUa(desktop, baseUa)
        if (ua.isNotBlank()) {
            connection.send(
                "Emulation.setUserAgentOverride",
                buildJsonObject {
                    put("userAgent", ua)
                    put("acceptLanguage", "zh-CN,zh;q=0.9,en;q=0.8")
                },
                sessionId = rootSessionId,
            )
        }
    }

    private suspend fun installSession(sessionId: String, isRoot: Boolean) {
        connection.send("Page.enable", sessionId = sessionId)
        connection.send("Runtime.enable", sessionId = sessionId)
        if (isRoot) {
            connection.send("Network.enable", sessionId = sessionId)
        }
        connection.send(
            "Runtime.addBinding",
            buildJsonObject {
                put("name", BINDING_NAME)
                put("executionContextName", WORLD_NAME)
            },
            sessionId = sessionId,
        )
        connection.send(
            "Page.addScriptToEvaluateOnNewDocument",
            buildJsonObject {
                put("source", BrowserScriptBundle.loadCdpScript())
                put("worldName", WORLD_NAME)
            },
            sessionId = sessionId,
        )
        runCatching {
            connection.send(
                "Target.setAutoAttach",
                buildJsonObject {
                    put("autoAttach", true)
                    put("waitForDebuggerOnStart", false)
                    put("flatten", true)
                },
                sessionId = sessionId,
            )
        }
    }

    private fun handleEvent(sessionId: String, method: String, params: JsonObject) {
        when (method) {
            "Target.attachedToTarget" -> {
                val childSid = params.string("sessionId") ?: return
                val targetInfo = params["targetInfo"] as? JsonObject
                val type = targetInfo?.string("type")
                if (type == "iframe" || type == "page") {
                    childSessions += childSid
                    scope.launch { runCatching { installSession(childSid, isRoot = false) } }
                }
            }
            "Target.detachedFromTarget" -> {
                val childSid = params.string("sessionId") ?: return
                childSessions.remove(childSid)
                contexts.keys.removeIf { it.startsWith("$childSid:") }
            }
            "Runtime.executionContextCreated" -> {
                val ctx = params["context"] as? JsonObject ?: return
                val ctxId = ctx.intValue("id") ?: return
                val name = ctx.string("name").orEmpty()
                if (name != WORLD_NAME) return
                val aux = ctx["auxData"] as? JsonObject
                val frameId = aux?.string("frameId").orEmpty()
                val origin = ctx.string("origin").orEmpty().ifBlank { CdpBrowserHelpers.originOf(url) }
                val isMain = sessionId == rootSessionId && (frameId == mainFrameId.value || mainFrameId.value.isEmpty())
                contexts[ctxKey(sessionId, ctxId)] = CdpContextHandle(sessionId, ctxId, frameId, origin, isMain)
            }
            "Runtime.executionContextDestroyed" -> {
                val ctxId = params.intValue("executionContextId") ?: return
                val removed = contexts.remove(ctxKey(sessionId, ctxId))
                if (removed != null && removed == mainContext) mainContext = null
            }
            "Runtime.executionContextsCleared" -> {
                contexts.keys.removeIf { it.startsWith("$sessionId:") }
                if (sessionId == rootSessionId) mainContext = null
            }
            "Runtime.bindingCalled" -> {
                if (params.string("name") != BINDING_NAME) return
                val raw = params.string("payload") ?: return
                val ctxId = params.intValue("executionContextId") ?: return
                val handle = contexts[ctxKey(sessionId, ctxId)]
                    ?: CdpContextHandle(sessionId, ctxId, "", CdpBrowserHelpers.originOf(url), sessionId == rootSessionId)
                receiveBridgeMessage(raw, handle)
            }
            "Page.frameStartedLoading" -> {
                if (sessionId == rootSessionId && params.string("frameId") == mainFrameId.value) {
                    navigationGeneration++
                    status = BrowserStatus.Loading
                    loadProgress = 15
                    finishedUrl = null
                    loadFailure = null
                    resetBridgeState()
                }
            }
            "Page.frameNavigated" -> {
                if (sessionId != rootSessionId) return
                val frame = params["frame"] as? JsonObject ?: return
                if (!frame.string("parentId").isNullOrBlank()) return
                mainFrameId.value = frame.string("id").orEmpty()
                val navUrl = frame.string("url").orEmpty()
                if (navUrl.startsWith("http://") || navUrl.startsWith("https://")) {
                    url = navUrl
                }
            }
            "Page.navigatedWithinDocument" -> {
                if (sessionId == rootSessionId && params.string("frameId") == mainFrameId.value) {
                    params.string("url")?.takeIf { it.isNotBlank() }?.let { url = it }
                }
            }
            "Page.loadEventFired" -> {
                if (sessionId != rootSessionId) return
                loadProgress = 100
                finishedUrl = url
                if (loadFailure == null && status == BrowserStatus.Loading) {
                    status = BrowserStatus.Ready
                }
                if (snapshot == null && loadFailure == null) {
                    scope.launch { requestSnapshot() }
                }
                snapshotSignal.value++
            }
            "Network.requestWillBeSent" -> {
                if (sessionId != rootSessionId) return
                val type = params.string("type")
                val frameId = params.string("frameId")
                if (type == "Document" && (frameId == mainFrameId.value || mainFrameId.value.isEmpty())) {
                    mainRequestId = params.string("requestId")
                }
            }
            "Network.responseReceived" -> {
                if (sessionId != rootSessionId) return
                val reqId = params.string("requestId")
                val type = params.string("type")
                if (type == "Document" && reqId != null && reqId == mainRequestId) {
                    val resp = params["response"] as? JsonObject ?: return
                    val code = resp.intValue("status") ?: return
                    val respUrl = resp.string("url") ?: url
                    if (code >= 400) {
                        loadFailure = BrowserLoadFailure.http(respUrl, code, resp.string("statusText"))
                        status = BrowserStatus.Failed
                        snapshotSignal.value++
                    }
                }
            }
            "Network.loadingFailed" -> {
                if (sessionId != rootSessionId) return
                val reqId = params.string("requestId")
                if (reqId != null && reqId == mainRequestId) {
                    if (params.boolean("canceled") == true) return
                    val errText = params.string("errorText").orEmpty()
                    val isTls = errText.contains("CERT", ignoreCase = true) || errText.contains("SSL", ignoreCase = true)
                    loadFailure = if (isTls) {
                        BrowserLoadFailure.tls(url, -1, errText)
                    } else {
                        BrowserLoadFailure.network(url, -1, errText)
                    }
                    status = BrowserStatus.Failed
                    snapshotSignal.value++
                }
            }
        }
    }

    private fun receiveBridgeMessage(raw: String, handle: CdpContextHandle) {
        val message = runCatching { parser.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val channelId = message.string("channelId") ?: return
        if (channelId in retiredChannels) return
        val event = message.string("event") ?: return
        if (frameRelay.handle(event, channelId, handle, message, handle.origin) || !handle.isMainFrame) return
        val currentId = mainChannelId
        if (currentId != null && currentId != channelId) return
        when (event) {
            "snapshot" -> {
                val snap = runCatching { parser.decodeFromJsonElement(BrowserSnapshot.serializer(), message) }.getOrNull()
                    ?: return
                if (currentId == null) mainChannelId = channelId
                mainContext = handle
                url = snap.url
                if (snap.title.isNotBlank()) title = snap.title
                snapshot = snap
                if (status == BrowserStatus.Loading) status = BrowserStatus.Ready
                snapshotSignal.value++
            }
            "reply" -> {
                val reqId = message["request"]?.jsonPrimitive?.intOrNull ?: return
                replies[reqId]?.complete(message["result"] as? JsonObject)
            }
        }
    }

    suspend fun request(command: JsonObject, timeoutMs: Long = 2_500L): JsonObject? {
        val ctx = mainContext ?: return null
        val id = nextRequestId.incrementAndGet()
        val deferred = CompletableDeferred<JsonObject?>()
        replies[id] = deferred
        try {
            val wrapped = buildJsonObject {
                command.forEach { (k, v) -> put(k, v) }
                put("request", id)
            }.toString()
            deliverToContext(ctx, wrapped)
            return withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            replies.remove(id)
        }
    }

    suspend fun sendDisplay(numbers: Boolean) {
        val ctx = mainContext ?: return
        val docId = snapshot?.documentId ?: return
        deliverToContext(
            ctx,
            buildJsonObject {
                put("op", "display")
                put("picking", false)
                put("manual", false)
                put("numbers", numbers)
                put("documentId", docId)
            }.toString(),
        )
    }

    suspend fun requestSnapshot() {
        val ctx = mainContext ?: contexts.values.firstOrNull { it.isMainFrame } ?: return
        deliverToContext(ctx, """{"op":"snapshot"}""")
    }

    fun prepareForNavigation(targetUrl: String) {
        url = targetUrl
        snapshot = null
        loadFailure = null
        finishedUrl = null
        loadProgress = 10
        status = BrowserStatus.Loading
        resetBridgeState()
    }

    private fun resetBridgeState() {
        mainChannelId?.let { retiredChannels.add(it) }
        mainChannelId = null
        mainContext = null
        frameRelay.clear()
        val pending = replies.values.toList()
        replies.clear()
        pending.forEach { it.complete(null) }
    }

    private suspend fun deliverToContext(handle: CdpContextHandle, jsonString: String) {
        runCatching {
            connection.send(
                "Runtime.evaluate",
                buildJsonObject {
                    put("contextId", handle.contextId)
                    put("expression", "if(typeof globalThis.__mioCdpRecv==='function')globalThis.__mioCdpRecv(${jsStringLiteral(jsonString)});")
                    put("returnByValue", true)
                },
                sessionId = handle.sessionId,
                timeoutMs = 3_000L,
            )
        }
    }

    fun close() {
        resetBridgeState()
        eventJob.cancel()
        scope.cancel()
    }

    private fun ctxKey(sessionId: String, contextId: Int): String = "$sessionId:$contextId"

    private companion object {
        const val WORLD_NAME = "MioBrowser"
        const val BINDING_NAME = "__mioCdpSend"
        val parser = Json { ignoreUnknownKeys = true }
    }
}
