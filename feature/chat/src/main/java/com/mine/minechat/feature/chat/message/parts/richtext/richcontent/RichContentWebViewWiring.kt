package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.content.Context
import android.content.Intent
import android.webkit.WebView
import androidx.webkit.WebViewAssetLoader

/**
 * 共享 WebView 的**装配面**（2026-10-12 P0 自 [RichContentHost] 拆出守 300 硬门；行为等价）：
 * 双资产加载器（壳域 + 卡片域）、卡片源供给、实例创建（含 client 装配）、外链外抛。
 *
 * 拆出理由：P0 引入卡片独立域（[RichContentAssetMap.CARD_ORIGIN]）后宿主类超硬门；本类收口
 * 「域 + 源 + client 组装」这组**同变更原因**的状态，宿主只留生命周期与激活语义。
 *
 * ⚠ **面板路径（`appassets/panel.html`）已随 P0 退役**：激活层 B 类改走卡片域
 * [RichContentAssetMap.CARD_URL]（同一份内存直供机制，只是换了域）⇒ 原 panel 供源与识别点是
 * 死代码，一并删除（两套近乎相同的域内供源只会招混淆）。
 */
internal class RichContentWebViewWiring(private val appContext: Context) {

    /** 壳域资产加载器（A 类 mermaid 壳；历史域，行为不变）。 */
    private val shellAssetLoader = WebViewAssetLoader.Builder()
        .setDomain(RichContentAssetMap.SHELL_HOST)
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
        .build()

    /** 卡片域资产加载器（卡片 HTML + 本地资产 Tailwind/js-yaml/FA，见 [RichContentAssetMap]）。 */
    private val cardAssetLoader = WebViewAssetLoader.Builder()
        .setDomain(RichContentAssetMap.CARD_HOST)
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
        .build()

    /**
     * 快照卡片页源（[RichContentAssetMap.CARD_URL] 供；@Volatile——`shouldInterceptRequest` 在非主线程回调）。
     */
    @Volatile
    var cardSource: String? = null

    /**
     * 激活卡片页源（[RichContentAssetMap.CARD_PANEL_URL] 供；与快照**分槽**——同源异径，见
     * [RichContentAssetMap.CARD_URL] KDoc：共用一槽会让两路的 onPageFinished 无法分辨）。
     */
    @Volatile
    var panelSource: String? = null

    /** 建实例（含 client 装配；外链交系统浏览器的回调住宿主，见 [RichContentWebViewClient]）。 */
    fun create(
        onPageFinished: (String) -> Unit,
        onPageError: (String) -> Unit,
        onProcessGone: (WebView) -> Boolean,
    ): WebView = createRichWebView(
        appContext,
        RichContentWebViewClient(
            cardSource = { cardSource },
            panelSource = { panelSource },
            assetLoader = shellAssetLoader,
            cardAssetLoader = cardAssetLoader,
            openExternal = { url -> runCatching { appContext.startActivity(Intent(Intent.ACTION_VIEW, url)) } },
            pageFinished = onPageFinished,
            pageError = onPageError,
            processGone = onProcessGone,
            cardUrl = RichContentAssetMap.CARD_URL,
            cardPanelUrl = RichContentAssetMap.CARD_PANEL_URL,
            assetHost = RichContentAssetMap.SHELL_HOST,
            cardHost = RichContentAssetMap.CARD_HOST,
        ),
    )
}