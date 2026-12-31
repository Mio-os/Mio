package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.websandbox.SandboxNetworkPolicy
import com.mine.mio.core.websandbox.SandboxWebViewClient
import com.mine.mio.core.websandbox.memoryHtmlResponse
import com.mine.mio.core.websandbox.withMimeAndCors

// 聊天富内容 WebViewClient 薄适配：复用 core:websandbox 的外网放行/外链/崩溃骨架；
// 常用 CDN（Tailwind / js-yaml / Font Awesome）优先命中 APK 本地资产（离线秒开），未命中则正常联网加载。
internal fun createRichContentWebViewClient(
    panelSource: () -> String?,
    assetLoader: WebViewAssetLoader,
    cardAssetLoader: WebViewAssetLoader,
    openExternal: (Uri) -> Unit,
    pageFinished: (String) -> Unit,
    pageError: (String) -> Unit,
    processGone: (WebView) -> Boolean,
    cardPanelUrl: String,
    assetHost: String,
    cardHost: String,
): WebViewClientCompat = SandboxWebViewClient(
    virtualHosts = setOf(assetHost, cardHost),
    networkPolicy = SandboxNetworkPolicy.AllowAllExternal,
    openExternal = openExternal,
    pageFinished = pageFinished,
    pageError = pageError,
    processGone = processGone,
    logTag = "RichRepro",
    interceptRequest = { request ->
        interceptRichRequest(request, panelSource, assetLoader, cardAssetLoader, cardPanelUrl, assetHost, cardHost)
    },
)

private fun interceptRichRequest(
    request: WebResourceRequest,
    panelSource: () -> String?,
    assetLoader: WebViewAssetLoader,
    cardAssetLoader: WebViewAssetLoader,
    cardPanelUrl: String,
    assetHost: String,
    cardHost: String,
): WebResourceResponse? {
    val url = request.url
    val text = url.toString()
    if (text == cardPanelUrl) return memoryHtmlResponse(panelSource())
    if (url.scheme == "https" && url.host == cardHost) return fixAssetMime(text, cardAssetLoader.shouldInterceptRequest(url))
    if (url.scheme == "https" && url.host == assetHost) return fixAssetMime(text, assetLoader.shouldInterceptRequest(url))
    if (url.scheme == "http" || url.scheme == "https") {
        val assetPath = RichContentAssetMap.assetPathOf(text)
        if (assetPath != null) {
            val local = Uri.parse(RichContentAssetMap.CARD_ORIGIN + RichContentAssetMap.ASSET_ROOT + assetPath)
            val response = fixAssetMime(local.toString(), cardAssetLoader.shouldInterceptRequest(local))
            if (response != null) return response
            MineLog.w("RichRepro", "本地资产缺失，回退联网加载：$assetPath")
        }
        // 未命中本地资产映射的外网资源（Three.js / ECharts / 外链图片 / 字体等）交还 WebView 正常联网加载。
        return null
    }
    return null
}

private fun fixAssetMime(url: String, response: WebResourceResponse?): WebResourceResponse? {
    val path = Uri.parse(url).path ?: return response
    return withMimeAndCors(RichContentAssetMap.mimeOfAsset(path), response)
}
