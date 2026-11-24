package com.mine.mio.core.browser

import android.content.Context
import android.webkit.WebView
import com.mine.mio.core.tools.local.webgrab.WebGrabTextFormat
import com.mine.mio.core.tools.local.webgrab.WebGrabTextPipeline
import com.mine.mio.core.tools.local.webgrab.WebGrabTextResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal data class BrowserReadRequest(
    val format: WebGrabTextFormat,
    val selector: String?,
    val slice: String?,
    val script: String?,
    val maxChars: Int,
)

internal sealed interface BrowserReadOutcome {
    data class Ok(
        val text: String,
        val totalChars: Int,
        val truncated: Boolean,
        val selectorFallback: Boolean = false,
    ) : BrowserReadOutcome
    data class Fail(val status: String, val reason: String) : BrowserReadOutcome
}

// 活页只读深读引擎：在 cloneNode(true) 克隆子树上去噪与转 Markdown，绝不破坏当前交互 DOM；
// 后处理（Markdown 修正 / slice 区间 / line: 与 /正则/ 筛选）100% 复用 core:tools 的 WebGrabTextPipeline。
internal object BrowserReadEngine {
    private const val BUF = "window.__mioReadBuf"
    private const val CHUNK = 60_000
    private const val MAX_RAW = 600_000

    suspend fun read(
        context: Context,
        view: WebView,
        request: BrowserReadRequest,
    ): BrowserReadOutcome {
        val turndownJs = if (request.format == WebGrabTextFormat.MARKDOWN) {
            WebGrabTextPipeline.loadTurndown(context)
        } else ""
        if (request.format == WebGrabTextFormat.MARKDOWN && turndownJs.isBlank()) {
            return BrowserReadOutcome.Fail("read_failed", "turndown.js 未加载")
        }
        val script = buildExtractJs(request.format, request.selector, turndownJs)
        val statusRaw = evalString(view, script, timeoutMs = 8_000L)
            ?: return BrowserReadOutcome.Fail("read_timeout", "页面读取超时")
        val status = WebGrabTextPipeline.decodeJsString(statusRaw)
        if (status.startsWith("__ERR__:")) {
            return BrowserReadOutcome.Fail("read_failed", status.removePrefix("__ERR__:"))
        }
        val selectorFallback = status.startsWith("F:")
        val lenToken = if (selectorFallback) status.removePrefix("F:") else status
        val totalLen = lenToken.toIntOrNull()
            ?: return BrowserReadOutcome.Fail("read_failed", "页面读取异常：$status")
        if (totalLen <= 0) {
            return BrowserReadOutcome.Fail("empty_page", "页面正文为空")
        }
        val cap = totalLen.coerceAtMost(MAX_RAW)
        val sb = StringBuilder(cap)
        var offset = 0
        while (offset < cap) {
            val end = (offset + CHUNK).coerceAtMost(cap)
            val chunkRaw = evalString(view, "($BUF||'').slice($offset,$end)", timeoutMs = 3_000L)
                ?: break
            sb.append(WebGrabTextPipeline.decodeJsString(chunkRaw))
            offset = end
        }
        evalString(view, "delete $BUF;''", timeoutMs = 1_000L)
        return withContext(Dispatchers.Default) {
            when (val composed = WebGrabTextPipeline.compose(
                raw = sb.toString(),
                format = request.format,
                sliceSpec = request.slice,
                script = request.script,
                maxChars = request.maxChars,
            )) {
                is WebGrabTextResult.Ok -> BrowserReadOutcome.Ok(
                    text = composed.text,
                    totalChars = composed.totalChars,
                    truncated = composed.truncated || totalLen > MAX_RAW,
                    selectorFallback = selectorFallback,
                )
                is WebGrabTextResult.Fail -> BrowserReadOutcome.Fail("filter_failed", composed.reason)
            }
        }
    }

    private fun buildExtractJs(format: WebGrabTextFormat, selector: String?, turndownJs: String): String {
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
                // 必须在深拷贝克隆节点上去噪，严禁改动当前活页面 DOM。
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

    private suspend fun evalString(view: WebView, js: String, timeoutMs: Long): String? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                view.evaluateJavascript(js) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        }
}

internal fun jsStringLiteral(value: String): String = buildString(value.length + 2) {
    append('"')
    for (ch in value) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\u2028' -> append("\\u2028")
            '\u2029' -> append("\\u2029")
            else -> append(ch)
        }
    }
    append('"')
}
