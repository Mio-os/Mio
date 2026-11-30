package com.mine.mio.core.browser.cdp

import com.mine.mio.core.browser.BrowserCookieHelper
import com.mine.mio.core.browser.BrowserEvalOutcome
import com.mine.mio.core.browser.BrowserHistoryEntry
import com.mine.mio.core.browser.BrowserHistorySample
import com.mine.mio.core.browser.BrowserReadOutcome
import com.mine.mio.core.browser.BrowserReadRequest
import com.mine.mio.core.browser.BrowserReadScripts
import com.mine.mio.core.browser.BrowserResult
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.browser.BrowserTraceCall
import com.mine.mio.core.browser.DEFAULT_BROWSER_ID
import com.mine.mio.core.browser.browserErrorPayload
import com.mine.mio.core.browser.intValue
import com.mine.mio.core.browser.jsStringLiteral
import com.mine.mio.core.browser.string
import com.mine.mio.core.tools.local.webgrab.WebGrabTextFormat
import com.mine.mio.core.tools.local.webgrab.WebGrabTextPipeline
import com.mine.mio.core.tools.local.webgrab.WebGrabTextResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

// CDP 活页深读、主世界 JS 求值、Cookie 读写与历史采样助手（自 CdpBrowserBackend 拆出守 400 行规矩）。
internal object CdpBrowserHelpers {

    suspend fun evalMainString(tab: CdpTabBridge, js: String, timeoutMs: Long): String? {
        val res = runCatching {
            tab.connection.send(
                "Runtime.evaluate",
                buildJsonObject { put("expression", js); put("returnByValue", true) },
                sessionId = tab.rootSessionId,
                timeoutMs = timeoutMs,
            )
        }.getOrNull() ?: return null
        return (res["result"] as? JsonObject)?.string("value")
    }

    suspend fun readPage(tab: CdpTabBridge, request: BrowserReadRequest): Pair<String, BrowserReadOutcome> {
        val turndownJs = if (request.format == WebGrabTextFormat.MARKDOWN) {
            WebGrabTextPipeline.loadTurndown()
        } else ""
        if (request.format == WebGrabTextFormat.MARKDOWN && turndownJs.isBlank()) {
            return tab.url to BrowserReadOutcome.Fail("read_failed", "turndown.js 未加载")
        }
        val script = BrowserReadScripts.buildExtractJs(request.format, request.selector, turndownJs)
        val status = evalMainString(tab, script, timeoutMs = 10_000L)
            ?: return tab.url to BrowserReadOutcome.Fail("read_timeout", "页面读取超时")
        if (status.startsWith("__ERR__:")) {
            return tab.url to BrowserReadOutcome.Fail("read_failed", status.removePrefix("__ERR__:"))
        }
        val fallback = status.startsWith("F:")
        val totalLen = (if (fallback) status.removePrefix("F:") else status).toIntOrNull()
            ?: return tab.url to BrowserReadOutcome.Fail("read_failed", "页面读取异常：$status")
        if (totalLen <= 0) return tab.url to BrowserReadOutcome.Fail("empty_page", "页面正文为空")
        val cap = totalLen.coerceAtMost(BrowserReadScripts.MAX_RAW)
        val raw = evalMainString(tab, "(${BrowserReadScripts.BUF}||'').slice(0,$cap)", timeoutMs = 8_000L).orEmpty()
        evalMainString(tab, "delete ${BrowserReadScripts.BUF};''", timeoutMs = 1_500L)
        val outcome = withContext(Dispatchers.Default) {
            when (val composed = WebGrabTextPipeline.compose(raw, request.format, request.slice, request.script, request.maxChars)) {
                is WebGrabTextResult.Ok -> BrowserReadOutcome.Ok(
                    text = composed.text,
                    totalChars = composed.totalChars,
                    truncated = composed.truncated || totalLen > BrowserReadScripts.MAX_RAW,
                    selectorFallback = fallback,
                )
                is WebGrabTextResult.Fail -> BrowserReadOutcome.Fail("filter_failed", composed.reason)
            }
        }
        return tab.url to outcome
    }

    suspend fun evalJs(tab: CdpTabBridge, expression: String, timeoutMs: Long): JsonObject {
        val clamped = timeoutMs.coerceIn(500L, 10_000L)
        val wrapped = """
            (async function(){
              function pack(v){
                if(typeof v==='undefined') return 'null';
                try { return JSON.stringify(v); } catch(e) { return JSON.stringify(String(v)); }
              }
              try {
                var val = await Promise.resolve((0, eval)(${jsStringLiteral(expression)}));
                return '__OK__:' + pack(val);
              } catch(e) {
                return '__ERR__:' + (e && e.message ? e.message : String(e));
              }
            })()
        """.trimIndent()
        val raw = withTimeoutOrNull(clamped + 1_000L) {
            val res = runCatching {
                tab.connection.send(
                    "Runtime.evaluate",
                    buildJsonObject {
                        put("expression", wrapped)
                        put("awaitPromise", true)
                        put("returnByValue", true)
                    },
                    sessionId = tab.rootSessionId,
                    timeoutMs = clamped + 500L,
                )
            }.getOrNull()
            (res?.get("result") as? JsonObject)?.string("value")
        }
        val outcome = when {
            raw == null -> BrowserEvalOutcome("eval_timeout", error = "脚本执行超时（${clamped}ms）")
            raw.startsWith("__OK__:") -> BrowserCookieHelper.finishEvalOk(raw.removePrefix("__OK__:"))
            raw.startsWith("__ERR__:") -> BrowserEvalOutcome("eval_error", error = raw.removePrefix("__ERR__:"))
            else -> BrowserEvalOutcome("eval_error", error = "未知求值结果：$raw")
        }
        return buildJsonObject {
            put("status", outcome.status)
            put("url", tab.url)
            outcome.resultJson?.let { put("result", it) }
            if (outcome.truncated) put("truncated", true)
            outcome.error?.let { put("error", it) }
        }
    }

    suspend fun handleCookies(tab: CdpTabBridge, action: String, resolvedDomain: String): JsonObject {
        val urls = buildJsonArray {
            add(JsonPrimitive("https://$resolvedDomain/"))
            add(JsonPrimitive("http://$resolvedDomain/"))
            if (tab.url.startsWith("http://") || tab.url.startsWith("https://")) {
                add(JsonPrimitive(tab.url))
            }
        }
        val res = tab.connection.send(
            "Network.getCookies",
            buildJsonObject { put("urls", urls) },
            sessionId = tab.rootSessionId,
        )
        val cookies = res["cookies"]?.jsonArray.orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter { c ->
                val d = c.string("domain")?.trimStart('.')?.lowercase().orEmpty()
                d == resolvedDomain || resolvedDomain.endsWith(".$d")
            }
        return when (action) {
            "list" -> {
                val pairs = cookies.map { it.string("name").orEmpty() to it.string("value").orEmpty() }
                buildJsonObject {
                    put("status", "ready")
                    put("domain", resolvedDomain)
                    put("count", pairs.size)
                    put("cookies", BrowserCookieHelper.formatCookiePairs(pairs))
                }
            }
            "clear_domain" -> {
                for (c in cookies) {
                    val name = c.string("name") ?: continue
                    val cDomain = c.string("domain") ?: resolvedDomain
                    val cPath = c.string("path") ?: "/"
                    tab.connection.send(
                        "Network.deleteCookies",
                        buildJsonObject {
                            put("name", name)
                            put("domain", cDomain)
                            put("path", cPath)
                        },
                        sessionId = tab.rootSessionId,
                    )
                }
                buildJsonObject {
                    put("status", "ready")
                    put("domain", resolvedDomain)
                    put("cleared", cookies.size)
                }
            }
            else -> browserErrorPayload("invalid_action")
        }
    }

    suspend fun withHistoryTrace(
        trace: BrowserTraceCall?,
        tab: CdpTabBridge,
        block: suspend () -> BrowserResult,
    ): BrowserResult {
        if (trace == null) return block()
        val before = readHistorySample(tab)
        val result = block()
        val after = readHistorySample(tab)
        return result.copy(historyTrace = trace.report(before, after, sameView = true, status = result.status))
    }

    private suspend fun readHistorySample(tab: CdpTabBridge): BrowserHistorySample? = runCatching {
        val hist = tab.connection.send("Page.getNavigationHistory", sessionId = tab.rootSessionId, timeoutMs = 2_000L)
        val idx = hist.intValue("currentIndex") ?: 0
        val entries = hist["entries"]?.jsonArray.orEmpty().map { el ->
            val obj = el.jsonObject
            BrowserHistoryEntry(obj.string("url"), obj.string("userTypedURL"))
        }
        BrowserHistorySample(
            timestampMs = System.currentTimeMillis(),
            index = idx,
            entries = entries,
            canGoBack = idx > 0,
            canGoForward = idx + 1 < entries.size,
            webViewUrl = tab.url,
        )
    }.getOrNull()

    fun originOf(rawUrl: String): String = runCatching {
        val u = java.net.URI(rawUrl)
        val port = if (u.port > 0) ":${u.port}" else ""
        if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) "${u.scheme}://${u.host}$port" else ""
    }.getOrDefault("")

    fun resolveUa(desktop: Boolean, baseUa: String): String {
        val clean = baseUa.ifBlank {
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        }
        if (desktop) return clean
        val ver = Regex("""Chrome/([0-9.]+)""").find(clean)?.groupValues?.getOrNull(1) ?: "131.0.0.0"
        return "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$ver Mobile Safari/537.36"
    }

    fun buildSessionPayload(
        status: String,
        running: Boolean,
        tabs: List<CdpTabBridge>,
        active: CdpTabBridge?,
    ): JsonObject = buildJsonObject {
        put("status", status)
        put("browser_id", DEFAULT_BROWSER_ID)
        put("headless", true)
        put("running", running && tabs.isNotEmpty())
        put("tab_count", tabs.size)
        active?.let {
            put("active_tab_id", it.id)
            put("url", it.url)
            put("title", it.title)
            put("desktop", it.desktopMode)
        }
        put("manual", false)
        put("tabs", buildJsonArray {
            for (tab in tabs) add(buildJsonObject {
                put("tab_id", tab.id)
                put("title", tab.title)
                put("url", tab.url)
                put("active", tab.id == active?.id)
                put("loading", tab.status == BrowserStatus.Loading)
                put("progress", tab.loadProgress)
                put("desktop", tab.desktopMode)
            })
        })
    }
}
