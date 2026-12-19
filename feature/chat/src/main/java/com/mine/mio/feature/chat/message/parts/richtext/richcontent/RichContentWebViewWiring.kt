package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import androidx.webkit.WebViewAssetLoader
import com.mine.mio.core.model.log.MineLog

private val ALLOWED_RICH_EXTERNAL_SCHEMES = setOf("http", "https", "mailto")

internal fun isAllowedRichExternalScheme(scheme: String?): Boolean =
    scheme != null && scheme.lowercase() in ALLOWED_RICH_EXTERNAL_SCHEMES

// 共享 WebView 的装配面：双资产加载器（壳域 + 卡片域）、卡片源供给、实例创建（含 client 装配）、外链外抛。
// 收口「域 + 源 + client 组装」这组同变更原因的状态，宿主只留生命周期与激活语义。
internal class RichContentWebViewWiring(private val appContext: Context) {

    // 壳域资产加载器（A 类 mermaid 壳）。
    private val shellAssetLoader = WebViewAssetLoader.Builder()
        .setDomain(RichContentAssetMap.SHELL_HOST)
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
        .build()

    // 卡片域资产加载器（卡片 HTML + 本地资产 Tailwind/js-yaml/FA）。
    private val cardAssetLoader = WebViewAssetLoader.Builder()
        .setDomain(RichContentAssetMap.CARD_HOST)
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
        .build()

    // 激活卡片页源（CARD_PANEL_URL 供，供源可能从 WebView 子线程读取）。
    @Volatile
    var panelSource: String? = null

    // 建实例（含 client 装配；外链交系统浏览器的回调住宿主）。
    fun create(
        onPageFinished: (String) -> Unit,
        onPageError: (String) -> Unit,
        onProcessGone: (WebView) -> Boolean,
    ): WebView = createRichWebView(
        appContext,
        createRichContentWebViewClient(
            panelSource = { panelSource },
            assetLoader = shellAssetLoader,
            cardAssetLoader = cardAssetLoader,
            openExternal = ::openExternalUri,
            pageFinished = onPageFinished,
            pageError = onPageError,
            processGone = onProcessGone,
            cardPanelUrl = RichContentAssetMap.CARD_PANEL_URL,
            assetHost = RichContentAssetMap.SHELL_HOST,
            cardHost = RichContentAssetMap.CARD_HOST,
        ),
    )

    private fun openExternalUri(url: Uri) {
        val scheme = url.scheme?.lowercase()
        if (!isAllowedRichExternalScheme(scheme)) {
            MineLog.w(TAG, "拦截非白名单富内容外链协议: scheme=${scheme ?: "<null>"}")
            return
        }
        val targetValid = when (scheme) {
            "http", "https" -> !url.host.isNullOrBlank()
            "mailto" -> !url.schemeSpecificPart.isNullOrBlank()
            else -> false
        }
        if (!targetValid) {
            MineLog.w(TAG, "拦截无效富内容外链目标: $url")
            return
        }
        try {
            appContext.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            MineLog.w(TAG, "打开富内容外链失败: $url", e)
        }
    }

    private companion object {
        const val TAG = "RichContentWebViewWiring"
    }
}
