package com.mine.mio.core.websandbox

import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebViewClientCompat
import com.mine.mio.core.model.log.MineLog
import java.io.ByteArrayInputStream

// 外网请求策略：默认 AllowAllExternal 开放标准 http/https 子资源渲染（Three.js / ECharts / 外链媒体等）；
// 安全隔离由独立 MioSandbox Profile、禁本地文件访问、无通用原生桥与主帧外链确认承担。
// 如需严格限制（如声明了 CSP 白名单的 MCP Apps），可使用 AllowHttpsHosts 或 Offline。
sealed interface SandboxNetworkPolicy {
    data object Offline : SandboxNetworkPolicy
    data object AllowAllExternal : SandboxNetworkPolicy
    data class AllowHttpsHosts(val hosts: Set<String>) : SandboxNetworkPolicy

    fun allowsExternal(scheme: String?, host: String?): Boolean = when (this) {
        Offline -> false
        AllowAllExternal -> !host.isNullOrBlank() &&
            (scheme.equals("https", ignoreCase = true) || scheme.equals("http", ignoreCase = true))
        is AllowHttpsHosts -> scheme.equals("https", ignoreCase = true) &&
            !host.isNullOrBlank() &&
            hosts.any { it.equals(host, ignoreCase = true) }
    }
}

// 通用沙箱 WebViewClient：虚拟域拦截 + 外网策略门控 + 同源导航放行 + 外链外抛 + 崩溃回调。
class SandboxWebViewClient(
    private val virtualHosts: Set<String>,
    private val interceptRequest: (WebResourceRequest) -> WebResourceResponse? = { null },
    private val networkPolicy: SandboxNetworkPolicy = SandboxNetworkPolicy.AllowAllExternal,
    private val openExternal: (Uri) -> Unit = {},
    private val pageFinished: (String) -> Unit = {},
    private val pageError: (String) -> Unit = {},
    private val processGone: (WebView) -> Boolean = { true },
    private val logTag: String = "SandboxClient",
) : WebViewClientCompat() {

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        // Chromium 回调栈内抛异常会直接击穿进程，兜底拦截降级为空响应。
        return runCatching { handleIntercept(request) }
            .onFailure { MineLog.w(logTag, "沙箱请求拦截异常（降级空响应）：${it.message}") }
            .getOrNull()
    }

    private fun handleIntercept(request: WebResourceRequest): WebResourceResponse? {
        interceptRequest(request)?.let { return it }
        val url = request.url
        val scheme = url.scheme
        if (scheme == "http" || scheme == "https") {
            return if (networkPolicy.allowsExternal(scheme, url.host)) null else emptySandboxResponse()
        }
        return null
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url
        val host = url.host
        if (url.scheme == "https" && host != null && host in virtualHosts) return false
        if (url.scheme == "about" || url.scheme == "data") return false
        if (url.scheme == "http" || url.scheme == "https") openExternal(url)
        return true
    }

    override fun onPageFinished(view: WebView, url: String) = pageFinished(url)

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceErrorCompat) {
        if (request.isForMainFrame) pageError(error.description.toString().ifBlank { "load-error" })
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean =
        processGone(view)
}

fun memoryHtmlResponse(source: String?): WebResourceResponse =
    WebResourceResponse("text/html", "utf-8", ByteArrayInputStream((source ?: "").toByteArray()))

fun emptySandboxResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

// 修正 MIME 并补 CORS 头（3 参构造避免 6 参构造状态码异常；跨虚拟域字体/模块资产必需）。
fun withMimeAndCors(mime: String, response: WebResourceResponse?): WebResourceResponse? {
    if (response == null) return null
    return WebResourceResponse(mime, response.encoding, response.data).apply {
        responseHeaders = mapOf("Access-Control-Allow-Origin" to "*")
    }
}
