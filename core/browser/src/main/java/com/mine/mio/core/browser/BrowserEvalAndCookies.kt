package com.mine.mio.core.browser

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import java.net.URI
import com.mine.mio.core.tools.local.webgrab.WebGrabTextPipeline
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

internal data class BrowserEvalOutcome(
    val status: String,
    val resultJson: String? = null,
    val error: String? = null,
    val truncated: Boolean = false,
)

// 主 JS 世界受控求值（支持同步表达式与 Promise）及 MioBrowser 专属 Cookie 诊断/单站清理。
internal object BrowserEvalAndCookies {
    private const val MAX_EVAL_CHARS = 32_000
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
        if (initial.startsWith("__OK__:")) return finishOk(initial.removePrefix("__OK__:"))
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
                if (poll.startsWith("__OK__:")) return finishOk(poll.removePrefix("__OK__:"))
                if (poll.startsWith("__ERR__:")) return BrowserEvalOutcome("eval_error", error = poll.removePrefix("__ERR__:"))
            }
            return BrowserEvalOutcome("eval_timeout", error = "异步 Promise 超时（${clamped}ms）")
        } finally {
            evalRaw(view, "delete window[${jsStringLiteral(slot)}];''", timeoutMs = 500L)
        }
    }

    private fun finishOk(data: String): BrowserEvalOutcome {
        val truncated = data.length > MAX_EVAL_CHARS
        val out = if (truncated) data.substring(0, MAX_EVAL_CHARS) else data
        return BrowserEvalOutcome("ready", resultJson = out, truncated = truncated)
    }

    private suspend fun evalRaw(view: WebView, js: String, timeoutMs: Long): String? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                view.evaluateJavascript(js) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        }

    // 严守红线：MULTI_PROFILE 可用时必须取 MioBrowser Profile 的 CookieManager，禁止碰默认 Profile。
    private fun mioCookieManager(): CookieManager? = runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getProfile("MioBrowser")?.cookieManager
        } else {
            CookieManager.getInstance()
        }
    }.getOrNull()

    fun listCookies(domain: String): JsonObject {
        val host = normalizeCookieDomain(domain) ?: return buildJsonObject {
            put("status", "invalid_domain")
        }
        val manager = mioCookieManager() ?: return buildJsonObject { put("status", "unavailable") }
        val raw = manager.getCookie("https://$host").orEmpty()
        val items = parseCookieHeader(raw)
        return buildJsonObject {
            put("status", "ready")
            put("domain", host)
            put("count", items.size)
            put("cookies", items)
        }
    }

    // 仅清理指定站点的可见 Cookie，绝不调用 removeAllCookies()，保护其它站点登录态。
    fun clearDomainCookies(domain: String): JsonObject {
        val host = normalizeCookieDomain(domain) ?: return buildJsonObject {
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

    internal fun normalizeCookieDomain(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.lowercase() in PLACEHOLDER_DOMAINS) return null
        val host = if (trimmed.contains("://")) runCatching { URI(trimmed).host }.getOrNull()
        else trimmed.substringBefore('/').substringBefore(':')
        return host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && !it.contains(' ') && it !in PLACEHOLDER_DOMAINS }
    }

    private val PLACEHOLDER_DOMAINS = setOf("null", "none", "undefined", "about:blank")

    internal fun maskCookieValue(value: String): String = when {
        value.length <= 6 -> "***"
        else -> "${value.take(3)}…${value.takeLast(2)}"
    }

    internal fun parseCookieHeader(raw: String): JsonArray = buildJsonArray {
        for (entry in raw.split(';')) {
            val pair = entry.trim()
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val name = if (eq > 0) pair.substring(0, eq).trim() else pair
            val value = if (eq > 0) pair.substring(eq + 1).trim() else ""
            if (name.isEmpty()) continue
            add(buildJsonObject {
                put("name", name)
                put("value_preview", maskCookieValue(value))
                put("length", value.length)
            })
        }
    }
}
