package com.mine.mio.core.browser

import com.mine.mio.core.tools.local.webgrab.WebGrabTextFormat
import java.net.URI
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** iframe 隔离世界消息中继器（WebView 与 CDP 通用）。 */
class BrowserFrameRelay<Proxy : Any>(
    private val actionPending: (Int) -> Boolean,
    private val send: (Proxy, String) -> Unit,
) {
    private val peers = mutableMapOf<String, Proxy>()

    fun handle(event: String, source: String, proxy: Proxy, message: JsonObject, origin: String): Boolean {
        when (event) {
            "frameOnline" -> peers.putIfAbsent(source, proxy)
            "frameOffline" -> if (peers[source] === proxy) peers.remove(source)
            "frameRelay" -> if (peers[source] === proxy) {
                val destination = message.string("to") ?: return true
                val recipient = peers[destination] ?: return true
                val body = message["body"] as? JsonObject ?: return true
                if (body.string("op") == "request") {
                    val command = body["command"] as? JsonObject ?: return true
                    if (command.string("op") in actionCommands) {
                        val request = (body["requestId"] as? JsonPrimitive)?.intOrNull
                        if (request == null || !actionPending(request)) {
                            deliver(proxy, destination, buildJsonObject {
                                put("op", "result")
                                body["rid"]?.let { put("rid", it) }
                                body["lease"]?.let { put("lease", it) }
                                put("result", buildJsonObject { put("status", "result_unconfirmed") })
                            })
                            return true
                        }
                    }
                }
                val payload = if (body.string("op") == "snapshot") {
                    JsonObject(body + ("origin" to JsonPrimitive(origin)))
                } else body
                deliver(recipient, source, payload)
            }
            else -> return false
        }
        return true
    }

    fun clear() = peers.clear()

    private fun deliver(recipient: Proxy, source: String, body: JsonObject) {
        send(recipient, buildJsonObject {
            put("op", "frameRelay")
            put("from", source)
            put("body", body)
        }.toString())
    }

    private companion object {
        val actionCommands = setOf("act", "measure")
    }
}

/** 活页深读共享 JS 脚本构造器（cloneNode 去噪 + Shadow DOM 穿透 + Turndown）。 */
object BrowserReadScripts {
    const val BUF = "window.__mioReadBuf"
    const val CHUNK = 60_000
    const val MAX_RAW = 600_000

    fun buildExtractJs(format: WebGrabTextFormat, selector: String?, turndownJs: String): String {
        val selLiteral = selector?.let(::jsStringLiteral) ?: "null"
        val formatLiteral = jsStringLiteral(format.wire)
        return """
            (function(){
              try {
                function queryDeep(s) {
                  if (!s) return null;
                  try {
                    var direct = document.querySelector(s);
                    if (direct) return direct;
                  } catch (e) { return null; }
                  var queue = [document];
                  var seen = 0;
                  while (queue.length && seen < 400) {
                    var cur = queue.shift();
                    var all = cur.querySelectorAll ? cur.querySelectorAll('*') : [];
                    for (var i = 0; i < all.length && seen < 400; i++, seen++) {
                      var sr = all[i].shadowRoot;
                      if (!sr) continue;
                      try {
                        var hit = sr.querySelector(s);
                        if (hit) return hit;
                      } catch (e) {}
                      queue.push(sr);
                    }
                  }
                  return null;
                }
                var sel = $selLiteral;
                var fmt = $formatLiteral;
                var target = sel ? queryDeep(sel) : null;
                var fallback = Boolean(sel && !target);
                function done() { return (fallback ? 'F:' : '') + String($BUF.length); }
                if (fmt === 'html') {
                  var html = target ? target.outerHTML : (document.documentElement ? document.documentElement.outerHTML : '');
                  $BUF = html || '';
                  return done();
                }
                if (!target) {
                  var ta = document.querySelector('textarea#read-only-cursor-text-area,textarea[data-testid="read-only-cursor-text-area"],textarea[readonly][aria-label*="file content" i]');
                  if (ta && ta.value && ta.value.trim()) {
                    $BUF = fmt === 'markdown' ? ('```\n' + ta.value + '\n```') : ta.value;
                    return done();
                  }
                  var pre = document.body && document.body.querySelector(':scope > pre');
                  if (pre && document.body.children.length === 1 && (pre.textContent || '').trim()) {
                    $BUF = pre.textContent || '';
                    return done();
                  }
                }
                var root = target;
                if (!root) {
                  var bodyLen = (document.body ? (document.body.textContent || '') : '').length;
                  var cands = document.querySelectorAll('article,main,[role=main]');
                  for (var i = 0; i < cands.length; i++) {
                    if ((cands[i].textContent || '').length >= bodyLen * 0.25) { root = cands[i]; break; }
                  }
                  if (!root) root = document.body;
                }
                if (!root) { $BUF = ''; return done(); }
                var clone = root.cloneNode(true);
                var kill = clone.querySelectorAll('script,style,noscript,template,iframe,svg,canvas,video,audio');
                for (var j = 0; j < kill.length; j++) {
                  if (kill[j].parentNode) kill[j].parentNode.removeChild(kill[j]);
                }
                if (!target) {
                  var chrome = clone.querySelectorAll('nav,aside,footer,dialog');
                  for (var k = 0; k < chrome.length; k++) {
                    if (chrome[k].parentNode) chrome[k].parentNode.removeChild(chrome[k]);
                  }
                }
                if (fmt === 'text') {
                  $BUF = (clone.textContent || '').replace(/\r\n?/g, '\n');
                  return done();
                }
                if (typeof window.__mioTurndown === 'undefined') {
                  $turndownJs
                  window.__mioTurndown = typeof TurndownService !== 'undefined' ? TurndownService : null;
                }
                if (!window.__mioTurndown) return '__ERR__:TurndownService 不可用';
                var svc = new window.__mioTurndown({ headingStyle: 'atx', codeBlockStyle: 'fenced' });
                $BUF = svc.turndown(clone) || '';
                return done();
              } catch (e) {
                return '__ERR__:' + (e && e.message ? e.message : String(e));
              }
            })()
        """.trimIndent()
    }
}

/** Cookie 域名归一化、脱敏与格式化（Android WebView 与 CDP 共用）。 */
object BrowserCookieHelper {
    const val MAX_EVAL_CHARS = 32_000
    private val PLACEHOLDER_DOMAINS = setOf("null", "none", "undefined", "about:blank")

    fun normalizeCookieDomain(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.lowercase() in PLACEHOLDER_DOMAINS) return null
        val host = if (trimmed.contains("://")) runCatching { URI(trimmed).host }.getOrNull()
        else trimmed.substringBefore('/').substringBefore(':')
        return host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && !it.contains(' ') && it !in PLACEHOLDER_DOMAINS }
    }

    fun maskCookieValue(value: String): String = when {
        value.length <= 6 -> "***"
        else -> "${value.take(3)}…${value.takeLast(2)}"
    }

    fun parseCookieHeader(raw: String): JsonArray = buildJsonArray {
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

    fun formatCookiePairs(pairs: List<Pair<String, String>>): JsonArray = buildJsonArray {
        for ((name, value) in pairs) {
            if (name.isBlank()) continue
            add(buildJsonObject {
                put("name", name)
                put("value_preview", maskCookieValue(value))
                put("length", value.length)
            })
        }
    }

    fun finishEvalOk(data: String): BrowserEvalOutcome {
        val truncated = data.length > MAX_EVAL_CHARS
        val out = if (truncated) data.substring(0, MAX_EVAL_CHARS) else data
        return BrowserEvalOutcome("ready", resultJson = out, truncated = truncated)
    }
}

data class BrowserTextSample(
    val present: Boolean?,
    val snapshot: BrowserSnapshot?,
    val text: String?,
)

suspend fun awaitNewBrowserText(
    presentBefore: Boolean?,
    active: () -> Boolean,
    observe: suspend () -> BrowserTextSample,
): BrowserResult {
    if (presentBefore != false) return BrowserResult("result_unconfirmed")
    var lastSample: BrowserTextSample? = null
    val confirmed = withTimeoutOrNull(2_500) {
        while (active()) {
            val sample = observe()
            if (!active()) return@withTimeoutOrNull null
            lastSample = sample
            if (sample.present == true) return@withTimeoutOrNull sample
            delay(110)
        }
        null
    }
    return if (confirmed != null) {
        BrowserResult("expected_text_observed", confirmed.snapshot, confirmed.text)
    } else {
        BrowserResult("result_unconfirmed", lastSample?.snapshot, lastSample?.text)
    }
}

/** WebView / 视图休眠门控（纯 JVM 可测）。 */
class BrowserPauseGate<V : Any>(
    private val pause: (V) -> Unit,
    private val resume: (V) -> Unit,
) {
    private var target: V? = null
    private var paused = false
    private var foreground = false
    private var panelVisible = true
    private var toolInFlight = 0
    private var loading = false

    val isPaused: Boolean get() = paused
    val isPanelVisible: Boolean get() = panelVisible

    fun attach(view: V) {
        target = view
        paused = false
        sync()
    }

    fun detach() {
        target = null
        paused = false
        loading = false
    }

    fun setForeground(visible: Boolean) {
        foreground = visible
        sync()
    }

    fun setPanelVisible(visible: Boolean) {
        panelVisible = visible
        sync()
    }

    fun setLoading(active: Boolean) {
        loading = active
        sync()
    }

    fun beginTool() {
        toolInFlight++
        sync()
    }

    fun endTool() {
        if (toolInFlight > 0) toolInFlight--
        sync()
    }

    private fun sync() {
        val view = target ?: return
        val wantPaused = !foreground || (!panelVisible && toolInFlight == 0 && !loading)
        if (wantPaused && !paused) {
            paused = true
            pause(view)
        } else if (!wantPaused && paused) {
            paused = false
            resume(view)
        }
    }
}
