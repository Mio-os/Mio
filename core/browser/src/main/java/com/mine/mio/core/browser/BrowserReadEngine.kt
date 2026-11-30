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

// Android WebView 活页只读深读引擎：JS 脚本构造与后处理 100% 复用 core:browser-core 的 BrowserReadScripts 与 core:tools 的 WebGrabTextPipeline。
internal object BrowserReadEngine {
    suspend fun read(
        context: Context,
        view: WebView,
        request: BrowserReadRequest,
    ): BrowserReadOutcome {
        val turndownJs = if (request.format == WebGrabTextFormat.MARKDOWN) {
            WebGrabTextPipeline.loadTurndown()
        } else ""
        if (request.format == WebGrabTextFormat.MARKDOWN && turndownJs.isBlank()) {
            return BrowserReadOutcome.Fail("read_failed", "turndown.js 未加载")
        }
        val script = BrowserReadScripts.buildExtractJs(request.format, request.selector, turndownJs)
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
        val cap = totalLen.coerceAtMost(BrowserReadScripts.MAX_RAW)
        val sb = StringBuilder(cap)
        var offset = 0
        while (offset < cap) {
            val end = (offset + BrowserReadScripts.CHUNK).coerceAtMost(cap)
            val chunkRaw = evalString(view, "(${BrowserReadScripts.BUF}||'').slice($offset,$end)", timeoutMs = 3_000L)
                ?: break
            sb.append(WebGrabTextPipeline.decodeJsString(chunkRaw))
            offset = end
        }
        evalString(view, "delete ${BrowserReadScripts.BUF};''", timeoutMs = 1_000L)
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
                    truncated = composed.truncated || totalLen > BrowserReadScripts.MAX_RAW,
                    selectorFallback = selectorFallback,
                )
                is WebGrabTextResult.Fail -> BrowserReadOutcome.Fail("filter_failed", composed.reason)
            }
        }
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
