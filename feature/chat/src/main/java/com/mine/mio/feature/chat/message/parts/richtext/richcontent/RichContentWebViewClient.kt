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
import com.mine.mio.core.websandbox.emptySandboxResponse
import com.mine.mio.core.websandbox.memoryHtmlResponse
import com.mine.mio.core.websandbox.withMimeAndCors

// 聊天富内容 WebViewClient 薄适配：复用 core:websandbox 的离线外网门控/外链/崩溃骨架，只保留双虚拟域与已知 CDN 本地资产映射。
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
    networkPolicy = SandboxNetworkPolicy.Offline,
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
            return fixAssetMime(local.toString(), cardAssetLoader.shouldInterceptRequest(local))
                ?: emptySandboxResponse().also { MineLog.w("RichRepro", "本地资产缺失（映射未命中文件）：$assetPath") }
        }
        if (RichContentAssetMap.isKnownUnmapped(text)) {
            MineLog.w("RichRepro", "未本地化依赖拦死（回落系统形态）：${text.take(80)}")
        }
        return emptySandboxResponse()
    }
    return null
}

private fun fixAssetMime(url: String, response: WebResourceResponse?): WebResourceResponse? {
    val path = Uri.parse(url).path ?: return response
    return withMimeAndCors(RichContentAssetMap.mimeOfAsset(path), response)
}
