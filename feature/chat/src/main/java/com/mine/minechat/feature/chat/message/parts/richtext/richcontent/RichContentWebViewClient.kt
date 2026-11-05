package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebViewClientCompat
import com.mine.minechat.core.model.log.MineLog
import java.io.ByteArrayInputStream

// 卡片/A 壳共用 WebView 客户端：卡片虚拟路径内存直供（有效 https origin，localStorage 可用）；
// 已知 CDN 映射 APK 内资产、未映射 http(s) 子资源空响应拦死、同源页内导航放行、外链主帧走系统浏览器。
internal class RichContentWebViewClient(
    private val cardSource: () -> String?,
    private val panelSource: () -> String?,
    private val assetLoader: androidx.webkit.WebViewAssetLoader,
    private val cardAssetLoader: androidx.webkit.WebViewAssetLoader,
    private val openExternal: (Uri) -> Unit,
    private val pageFinished: (String) -> Unit,
    private val pageError: (String) -> Unit,
    private val processGone: (WebView) -> Boolean,
    private val cardUrl: String,
    private val cardPanelUrl: String,
    private val assetHost: String,
    private val cardHost: String,
) : WebViewClientCompat() {

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        // ⚠ 本函数在 Chromium 回调栈内执行，抛任何异常 = 整个应用崩溃；故兜底吞异常降级为空响应。
        return runCatching { intercept(request) }
            .onFailure { MineLog.w(TAG, "资产拦截异常（降级空响应不崩应用）：${it.message}") }
            .getOrNull()
    }

    private fun intercept(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        val text = url.toString()
        // 卡片页内存直供（真源 ⇒ storage 可用）；两条路径分槽，避免快照/激活两路互相唤醒。
        if (text == cardUrl) return memoryResponse(cardSource())
        if (text == cardPanelUrl) return memoryResponse(panelSource())
        // 本地资产域
        if (url.scheme == "https" && url.host == cardHost) return fixAssetMime(text, cardAssetLoader.shouldInterceptRequest(url))
        if (url.scheme == "https" && url.host == assetHost) return fixAssetMime(text, assetLoader.shouldInterceptRequest(url))
        if (url.scheme == "http" || url.scheme == "https") {
            // **本地资产映射**（P0）：已知 CDN → APK 内资产（改写为卡片域虚拟路径）
            val assetPath = RichContentAssetMap.assetPathOf(text)
            if (assetPath != null) {
                val local = Uri.parse(RichContentAssetMap.CARD_ORIGIN + RichContentAssetMap.ASSET_ROOT + assetPath)
            // ⚠ MIME 必须自己给：WebViewAssetLoader 按扩展名猜且表里没有 woff2，猜不出兜底 text/plain ⇒ 字体被拒。
                return fixAssetMime(local.toString(), cardAssetLoader.shouldInterceptRequest(local))
                    ?: emptyResponse().also { MineLog.w(TAG, "本地资产缺失（映射未命中文件）：$assetPath") }
            }
            if (RichContentAssetMap.isKnownUnmapped(text)) {
                MineLog.w(TAG, "未本地化依赖拦死（回落系统形态）：${text.take(80)}")
            }
            return emptyResponse() // D10 网络关：非本地资产一律空响应
        }
        return null
    }

    // 换资产响应的 MIME 为按扩展名的真值并补 CORS 头（流原样保留）；入参 null 原样返回交调用方回落。
    // ⚠ 必须走 3 参构造（6 参构造状态码 < 100 会抛异常 = 应用崩溃）；CORS 头因映射后字体请求跨源必需。
    private fun fixAssetMime(url: String, response: WebResourceResponse?): WebResourceResponse? {
        if (response == null) return null
        val path = Uri.parse(url).path ?: return response
        val fixed = WebResourceResponse(
            RichContentAssetMap.mimeOfAsset(path),
            response.encoding,
            response.data,
        )
        fixed.responseHeaders = mapOf("Access-Control-Allow-Origin" to "*")
        return fixed
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url
        val host = url.host
        if (url.scheme == "https" && (host == assetHost || host == cardHost)) return false
        if (url.scheme == "about" || url.scheme == "data") return false
        if (url.scheme == "http" || url.scheme == "https") openExternal(url)
        return true // 外链/未知 scheme 一律不在 App 内导航（B 类外链契约）
    }

    override fun onPageFinished(view: WebView, url: String) {
        pageFinished(url) // B 类首帧链的第一环（引擎单飞挂起时才消费）
    }

    // 主帧装载错误 → 激活层保罩转 Failed；子资源错误忽略。
    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: androidx.webkit.WebResourceErrorCompat) {
        if (request.isForMainFrame) pageError(error.description?.toString() ?: "load-error")
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean =
        processGone(view)

    private fun memoryResponse(source: String?): WebResourceResponse =
        WebResourceResponse("text/html", "utf-8", ByteArrayInputStream((source ?: "").toByteArray()))

    private fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    private companion object {
        const val TAG = "RichRepro"
    }
}