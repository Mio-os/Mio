package com.mine.mio.core.browser

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import com.mine.mio.core.tools.local.webgrab.WebGrabTextPipeline
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

// Android WebView 主 JS 世界受控求值及 MioBrowser 专属 Cookie 操作（通用归一/脱敏复用 BrowserCookieHelper）。
internal object BrowserEvalAndCookies {
    private val evalCounter = AtomicInteger(0)

    suspend fun evaluate(view: WebView, expression: String, timeoutMs: Long): BrowserEvalOutcome {
        val clamped = timeoutMs.coerceIn(500L, 10_000L)
        val slot = "__mioEval_${evalCounter.incrementAndGet()}"
        val exprLiteral = jsStringLiteral(expression)
        val launchJs = """
            (function(){
              var k = ${jsStringLiteral(slot)};
              window[k] = { done: false };
              function pack(v) {
                if (typeof v === 'undefined') return 'null';
                try { return JSON.stringify(v); } catch (e) { return JSON.stringify(String(v)); }
              }
              try {
                var val = (0, eval)($exprLiteral);
                if (val && (typeof val === 'object' || typeof val === 'function') && typeof val.then === 'function') {
                  val.then(
                    function(r){ window[k] = { done: true, ok: true, data: pack(r) }; },
                    function(err){ window[k] = { done: true, ok: false, err: (err && err.message) ? err.message : String(err) }; }
                  );
                  return '__PENDING__';
                }
                delete window[k];
                return '__OK__:' + pack(val);
              } catch (e) {
                delete window[k];
                return '__ERR__:' + (e && e.message ? e.message : String(e));
              }
            })()
        """.trimIndent()
        val initialRaw = evalRaw(view, launchJs, timeoutMs = 2_000L)
            ?: return BrowserEvalOutcome("eval_timeout", error = "脚本启动超时")
        val initial = WebGrabTextPipeline.decodeJsString(initialRaw)
        if (initial.startsWith("__OK__:")) return BrowserCookieHelper.finishEvalOk(initial.removePrefix("__OK__:"))
        if (initial.startsWith("__ERR__:")) return BrowserEvalOutcome("eval_error", error = initial.removePrefix("__ERR__:"))
        if (initial != "__PENDING__") return BrowserEvalOutcome("eval_error", error = "未知求值结果：$initial")

        val deadline = System.currentTimeMillis() + clamped
        val pollJs = """
            (function(){
              var k = ${jsStringLiteral(slot)};
              var s = window[k];
              if (!s || !s.done) return '__WAIT__';
              delete window[k];
              return s.ok ? ('__OK__:' + s.data) : ('__ERR__:' + s.err);
            })()
        """.trimIndent()
        try {
            while (System.currentTimeMillis() < deadline) {
                delay(35L)
                val pollRaw = evalRaw(view, pollJs, timeoutMs = 1_000L) ?: continue
                val poll = WebGrabTextPipeline.decodeJsString(pollRaw)
                if (poll.startsWith("__OK__:")) return BrowserCookieHelper.finishEvalOk(poll.removePrefix("__OK__:"))
                if (poll.startsWith("__ERR__:")) return BrowserEvalOutcome("eval_error", error = poll.removePrefix("__ERR__:"))
            }
            return BrowserEvalOutcome("eval_timeout", error = "异步 Promise 超时（${clamped}ms）")
        } finally {
            withContext(NonCancellable) {
                evalRaw(view, "delete window[${jsStringLiteral(slot)}];''", timeoutMs = 500L)
            }
        }
    }

    private suspend fun evalRaw(view: WebView, js: String, timeoutMs: Long): String? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                view.evaluateJavascript(js) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        }

    private fun mioCookieManager(): CookieManager? = runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getProfile("MioBrowser")?.cookieManager
        } else {
            CookieManager.getInstance()
        }
    }.getOrNull()

    fun listCookies(domain: String): JsonObject {
        val host = BrowserCookieHelper.normalizeCookieDomain(domain) ?: return buildJsonObject {
            put("status", "invalid_domain")
        }
        val manager = mioCookieManager() ?: return buildJsonObject { put("status", "unavailable") }
        val raw = manager.getCookie("https://$host").orEmpty()
        val items = BrowserCookieHelper.parseCookieHeader(raw)
        return buildJsonObject {
            put("status", "ready")
            put("domain", host)
            put("count", items.size)
            put("cookies", items)
        }
    }

    fun clearDomainCookies(domain: String): JsonObject {
        val host = BrowserCookieHelper.normalizeCookieDomain(domain) ?: return buildJsonObject {
            put("status", "invalid_domain")
        }
        val manager = mioCookieManager() ?: return buildJsonObject { put("status", "unavailable") }
        val url = "https://$host"
        val raw = manager.getCookie(url).orEmpty()
        val names = raw.split(';').mapNotNull { entry ->
            entry.substringBefore('=').trim().takeIf { it.isNotEmpty() }
        }
        for (name in names) {
            manager.setCookie(url, "$name=; Max-Age=0; Path=/")
            manager.setCookie(url, "$name=; Max-Age=0; Domain=.$host; Path=/")
        }
        manager.flush()
        return buildJsonObject {
            put("status", "ready")
            put("domain", host)
            put("cleared", names.size)
        }
    }

    internal fun normalizeCookieDomain(raw: String): String? = BrowserCookieHelper.normalizeCookieDomain(raw)
    internal fun maskCookieValue(value: String): String = BrowserCookieHelper.maskCookieValue(value)
    internal fun parseCookieHeader(raw: String): JsonArray = BrowserCookieHelper.parseCookieHeader(raw)
}
