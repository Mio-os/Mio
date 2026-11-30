package com.mine.mio.core.browser.cdp

import com.mine.mio.core.browser.boolean
import com.mine.mio.core.browser.intValue
import com.mine.mio.core.browser.string
import com.mine.mio.core.tools.local.webgrab.GrabFormat
import com.mine.mio.core.tools.local.webgrab.GrabOutcome
import com.mine.mio.core.tools.local.webgrab.HttpWebPageFetcher
import com.mine.mio.core.tools.local.webgrab.WebGrabHeaders
import com.mine.mio.core.tools.local.webgrab.WebGrabRetryPolicy
import com.mine.mio.core.tools.local.webgrab.WebGrabScript
import com.mine.mio.core.tools.local.webgrab.WebGrabTextPipeline
import com.mine.mio.core.tools.local.webgrab.WebPageFetcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 桌面 / 云端无头 Chromium 网页抓取引擎（实现 `WebPageFetcher`）：
 * - 每次抓取在共享浏览器进程内创建独立临时 Target，抓完立即关闭释放内存，不污染 `browser_tabs`；
 * - 模块级串行闸保护内存；完整支持 JS 渲染 SPA、判稳轮询、429/403/503 站点根预热重试与 `GrabFormat.Custom`；
 * - 若宿主机无浏览器且关闭自动下载，普通 markdown/html/text 自动降级为静态 `HttpWebPageFetcher`。
 */
class CdpWebPageFetcher(
    private val processManager: CdpBrowserProcessManager,
    private val httpFallback: HttpWebPageFetcher? = null,
    private val turndownProvider: () -> String = { WebGrabTextPipeline.loadTurndown() },
) : WebPageFetcher {

    override suspend fun fetch(url: String, format: GrabFormat): GrabOutcome = SHARED_GATE.withLock {
        val conn = try {
            processManager.ensureConnected()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (format !is GrabFormat.Custom && httpFallback != null) {
                return@withLock httpFallback.fetch(url, format)
            }
            return@withLock GrabOutcome.Fail("浏览器抓取引擎不可用：${e.message ?: e.javaClass.simpleName}")
        }
        fetchWithRetry(conn, url, format)
    }

    private suspend fun fetchWithRetry(conn: CdpConnection, url: String, format: GrabFormat): GrabOutcome {
        val retry = WebGrabRetryPolicy(url)
        while (true) {
            when (val res = fetchOnce(conn, url, format, warmUp = false)) {
                is AttemptResult.Done -> return res.outcome
                is AttemptResult.Rejected -> {
                    retry.onMainFrameStatus(res.status)
                    when (val decision = retry.decide()) {
                        WebGrabRetryPolicy.Action.Proceed -> return GrabOutcome.Fail(WebGrabHeaders.rejectionHint(res.status))
                        is WebGrabRetryPolicy.Action.Fail -> return GrabOutcome.Fail(decision.message)
                        is WebGrabRetryPolicy.Action.WarmUpRetry -> {
                            fetchOnce(conn, decision.origin, GrabFormat.TEXT, warmUp = true)
                            retry.onWarmUpFinished()
                        }
                    }
                }
            }
        }
    }

    private sealed interface AttemptResult {
        data class Done(val outcome: GrabOutcome) : AttemptResult
        data class Rejected(val status: Int) : AttemptResult
    }

    private suspend fun fetchOnce(
        conn: CdpConnection,
        url: String,
        format: GrabFormat,
        warmUp: Boolean,
    ): AttemptResult {
        var targetId: String? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val created = conn.send("Target.createTarget", buildJsonObject { put("url", "about:blank") })
            targetId = created.string("targetId")
                ?: return AttemptResult.Done(GrabOutcome.Fail("无法创建抓取页面"))
            val attached = conn.send(
                "Target.attachToTarget",
                buildJsonObject { put("targetId", targetId); put("flatten", true) },
            )
            val sid = attached.string("sessionId")
                ?: return AttemptResult.Done(GrabOutcome.Fail("无法附着抓取页面"))

            conn.send("Page.enable", sessionId = sid)
            conn.send("Runtime.enable", sessionId = sid)
            conn.send("Network.enable", sessionId = sid)
            conn.send(
                "Emulation.setDeviceMetricsOverride",
                buildJsonObject {
                    put("width", 1280)
                    put("height", 2400)
                    put("deviceScaleFactor", 1)
                    put("mobile", false)
                },
                sessionId = sid,
            )
            val headers = if (warmUp) WebGrabHeaders.warmUpHeaders() else WebGrabHeaders.headersFor(url)
            if (headers.isNotEmpty()) {
                conn.send(
                    "Network.setExtraHTTPHeaders",
                    buildJsonObject {
                        put("headers", buildJsonObject { headers.forEach { (k, v) -> put(k, v) } })
                    },
                    sessionId = sid,
                )
            }
            val ua = processManager.browserUserAgent
            if (ua.isNotBlank()) {
                conn.send(
                    "Emulation.setUserAgentOverride",
                    buildJsonObject {
                        put("userAgent", ua)
                        put("acceptLanguage", WebGrabHeaders.ACCEPT_LANGUAGE)
                    },
                    sessionId = sid,
                )
            }

            val frameTree = conn.send("Page.getFrameTree", sessionId = sid)
            val mainFrameId = ((frameTree["frameTree"] as? JsonObject)?.get("frame") as? JsonObject)
                ?.string("id").orEmpty()

            val loaded = MutableStateFlow(false)
            var mainReqId: String? = null
            var rejectedStatus: Int? = null
            var loadError: String? = null
            var finalUrl = url

            val job = scope.launch {
                conn.events.collect { ev ->
                    if (ev.sessionId != sid) return@collect
                    when (ev.method) {
                        "Network.requestWillBeSent" -> {
                            if (ev.params.string("type") == "Document" && ev.params.string("frameId") == mainFrameId) {
                                mainReqId = ev.params.string("requestId")
                            }
                        }
                        "Network.responseReceived" -> {
                            val reqId = ev.params.string("requestId")
                            if (ev.params.string("type") == "Document" && reqId != null && reqId == mainReqId) {
                                val resp = ev.params["response"] as? JsonObject
                                val code = resp?.intValue("status") ?: return@collect
                                resp.string("url")?.takeIf { it.isNotBlank() }?.let { finalUrl = it }
                                if (WebGrabHeaders.isRejected(code)) {
                                    rejectedStatus = code
                                    loaded.value = true
                                }
                            }
                        }
                        "Network.loadingFailed" -> {
                            val reqId = ev.params.string("requestId")
                            if (reqId != null && reqId == mainReqId && ev.params.boolean("canceled") != true) {
                                loadError = ev.params.string("errorText") ?: "加载失败"
                                loaded.value = true
                            }
                        }
                        "Page.frameNavigated" -> {
                            val frame = ev.params["frame"] as? JsonObject
                            if (frame?.string("id") == mainFrameId) {
                                frame.string("url")?.takeIf { it.startsWith("http") }?.let { finalUrl = it }
                            }
                        }
                        "Page.loadEventFired" -> loaded.value = true
                    }
                }
            }

            try {
                val nav = conn.send("Page.navigate", buildJsonObject { put("url", url) }, sessionId = sid)
                val navErr = nav.string("errorText")
                if (!navErr.isNullOrBlank()) {
                    return AttemptResult.Done(GrabOutcome.Fail("网页加载失败：$navErr"))
                }
                val finished = withTimeoutOrNull(LOAD_TIMEOUT_MS) { loaded.first { it } } != null
                if (!finished) {
                    return AttemptResult.Done(GrabOutcome.Fail("网页加载超时（${LOAD_TIMEOUT_MS / 1000}s）"))
                }
                rejectedStatus?.let { return AttemptResult.Rejected(it) }
                loadError?.let { return AttemptResult.Done(GrabOutcome.Fail("网页加载失败：$it")) }
                if (warmUp) {
                    delay(400L)
                    return AttemptResult.Done(GrabOutcome.Ok("", finalUrl, false))
                }

                // 伪造可见性 + 判稳轮询（同 WebGrabSession 纪律）
                evalIgnore(conn, sid, WebGrabScript.forceVisible())
                awaitSettled(conn, sid)

                val script = when (format) {
                    GrabFormat.HTML -> WebGrabScript.html()
                    GrabFormat.TEXT -> WebGrabScript.text()
                    GrabFormat.MARKDOWN -> {
                        val td = turndownProvider()
                        if (td.isBlank()) return AttemptResult.Done(GrabOutcome.Fail("turndown.js 未加载"))
                        WebGrabScript.markdown(td)
                    }
                    is GrabFormat.Custom -> format.produceJs
                }
                val len = evalLong(conn, sid, script, timeoutMs = 10_000L)
                if (len <= 0L) {
                    return AttemptResult.Done(GrabOutcome.Ok("", finalUrl, false))
                }
                val truncated = len > MAX_OUTPUT_CHARS
                val total = len.coerceAtMost(MAX_OUTPUT_CHARS.toLong()).toInt()
                val text = evalString(conn, sid, WebGrabScript.chunk(0, total), timeoutMs = 10_000L).orEmpty()
                evalIgnore(conn, sid, WebGrabScript.release())
                val liveUrl = evalString(conn, sid, "location.href", timeoutMs = 1_500L)
                    ?.takeIf { it.startsWith("http") } ?: finalUrl
                return AttemptResult.Done(GrabOutcome.Ok(text, liveUrl, truncated))
            } finally {
                job.cancel()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return AttemptResult.Done(GrabOutcome.Fail("网页抓取异常：${e.message ?: e.javaClass.simpleName}"))
        } finally {
            scope.cancel()
            if (targetId != null) {
                runCatching {
                    conn.send("Target.closeTarget", buildJsonObject { put("targetId", targetId) }, timeoutMs = 2_000L)
                }
            }
        }
    }

    private suspend fun awaitSettled(conn: CdpConnection, sid: String) {
        var lastLen = -1
        for (round in 1..MAX_POLL_ROUNDS) {
            val len = evalInt(conn, sid, LEN_JS)
            if (len > 0 && len == lastLen) return
            lastLen = len
            delay(POLL_INTERVAL_MS)
        }
    }

    companion object {
        val SHARED_GATE = Mutex()
        const val LOAD_TIMEOUT_MS = 20_000L
        const val POLL_INTERVAL_MS = 250L
        const val MAX_POLL_ROUNDS = 16
        const val MAX_OUTPUT_CHARS = 2_000_000
        const val LEN_JS =
            "(function(){try{return (document.body?(document.body.textContent||''):'').length;}catch(e){return -1;}})()"

        internal suspend fun evalIgnore(conn: CdpConnection, sid: String, js: String) {
            runCatching {
                conn.send(
                    "Runtime.evaluate",
                    buildJsonObject { put("expression", js); put("returnByValue", true) },
                    sessionId = sid,
                    timeoutMs = 3_000L,
                )
            }
        }

        internal suspend fun evalString(conn: CdpConnection, sid: String, js: String, timeoutMs: Long = 5_000L): String? {
            val res = runCatching {
                conn.send(
                    "Runtime.evaluate",
                    buildJsonObject { put("expression", js); put("returnByValue", true) },
                    sessionId = sid,
                    timeoutMs = timeoutMs,
                )
            }.getOrNull() ?: return null
            return (res["result"] as? JsonObject)?.string("value")
        }

        internal suspend fun evalInt(conn: CdpConnection, sid: String, js: String): Int {
            val res = runCatching {
                conn.send(
                    "Runtime.evaluate",
                    buildJsonObject { put("expression", js); put("returnByValue", true) },
                    sessionId = sid,
                    timeoutMs = 3_000L,
                )
            }.getOrNull() ?: return -1
            return (res["result"] as? JsonObject)?.get("value")?.jsonPrimitive?.intOrNull ?: -1
        }

        internal suspend fun evalLong(conn: CdpConnection, sid: String, js: String, timeoutMs: Long = 5_000L): Long {
            val res = runCatching {
                conn.send(
                    "Runtime.evaluate",
                    buildJsonObject { put("expression", js); put("returnByValue", true) },
                    sessionId = sid,
                    timeoutMs = timeoutMs,
                )
            }.getOrNull() ?: return -1L
            return (res["result"] as? JsonObject)?.get("value")?.jsonPrimitive?.longOrNull ?: -1L
        }
    }
}
