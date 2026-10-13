package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebViewClientCompat
import com.mine.minechat.core.model.log.MineLog
import java.io.ByteArrayInputStream

/**
 * 卡片/A 壳共用 WebView 客户端（2026-10-11 自 [RichContentHost] 拆出守 300 硬门；2026-10-12 P0 加本地资产）：
 * - **卡片虚拟路径** [cardSource] 内存直供（**2026-10-12 P0**：卡片页住 [RichContentAssetMap.CARD_ORIGIN]
 *   ⇒ 有效 https origin，`localStorage` 可用 + 与壳域存储隔离；原 `about:blank` 是 opaque origin，
 *   卡片 `setItem` 抛 SecurityError 致初始化链断——实测样本实证）；
 * - **本地资产供给**（**2026-10-12 P0**）：已知 CDN URL（Tailwind Play CDN / js-yaml / Font Awesome）
 *   经 [RichContentAssetMap.assetPathOf] 映射到 APK 内资产 ⇒ **源码零重写**、断网可用（见该表 KDoc）；
 * - 卡片域/壳域 → 本地资产；**未映射的 http(s) 子资源一律空响应拦死**（D10 网络关：
 *   Google Fonts 等未本地化依赖照旧回落——不静默假装成功）；
 * - **同源页内导航放行**（AI 页内标签 = 锚点主帧导航；旧外链全拦死会把锚点点击扔系统浏览器——
 *   虚拟路径外部打不开、页内交互全瘫，2026-10-11 真机实证）；about/data 子资源放行；
 * - 外链主帧 → [openExternal] 系统浏览器；onPageFinished 路由进 B 引擎首帧链；
 * - 渲染进程崩 → [processGone]（宿主自处理销毁重建，D5）。
 *
 * ⚠ **面板虚拟路径（appassets/panel.html）已随 P0 退役**：激活层 B 类改走卡片域（同机制换域）
 * ⇒ 原面板分支删除，不留双份近同代码。
 */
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
        // ⚠ **本函数在 Chromium 回调栈内执行：抛任何异常 = 整个应用崩溃**（2026-10-12 真机实证：
        // `WebResourceResponse` 6 参构造因状态码未设抛 IllegalArgumentException，直接被 crashbox
        // 记为 java_crash）。但「崩溃」与「某个子资源取不到」的代价完全不对等——后者最坏退化成
        // 缺资源的卡片（且宁缺勿假），前者是用户丢整个会话。故**兜底吞异常降级为空响应**：
        // 单个资源失败绝不允许升级为应用崩溃。
        return runCatching { intercept(request) }
            .onFailure { MineLog.w(TAG, "资产拦截异常（降级空响应不崩应用）：${it.message}") }
            .getOrNull()
    }

    private fun intercept(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        val text = url.toString()
        // 卡片页：内存直供（真源 ⇒ storage 可用）。**两条路径分槽**——快照/激活共用一个实例，
        // onPageFinished 按 URL 路由，同 URL 会让两路互相唤醒（见 RichContentAssetMap.CARD_URL KDoc）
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
                // ⚠ **MIME 必须自己给**（2026-10-12 P0 修）：WebViewAssetLoader 按扩展名猜，其表里
                // **没有 woff2**（也没有 ttf/otf/eot），猜不出时兜底 `text/plain` ⇒ Chromium 拒收字体
                // ⇒ Font Awesome 图标全退化成「叉框」（真机症状）。见 mimeOfAsset KDoc。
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

    /**
     * 把资产响应的 MIME 换成我们按扩展名给的真值，并补 CORS 头（流原样保留）。
     * 入参 null（资产不存在）原样返回，交调用方决定回落。
     *
     * ⚠ **必须走 3 参构造**（2026-10-12 真机崩溃实证）：`WebViewAssetLoader` 的响应**不带 HTTP
     * 状态码**（`statusCode` 未设 < 100），而 6 参构造 `WebResourceResponse(mime, enc, code, reason,
     * headers, stream)` 内部走 `setStatusCodeAndReasonPhrase`，**状态码 < 100 抛
     * `IllegalArgumentException: statusCode can't be less than 100`** ⇒ 该异常在
     * `shouldInterceptRequest` 内抛出 = **整个应用当场崩溃**（不是渲染失败，是崩）。
     * 本体只需换 MIME ⇒ 用 3 参构造（不碰状态码，语义 = 默认成功）。
     * 教训：**换 MIME 不该顺手重建整个响应**——多传的字段每一个都是新的崩溃面。
     *
     * ⚠ **为什么还要补 `Access-Control-Allow-Origin`**：映射是「Chrome 以为在 cdn.jsdelivr.net、
     * 实际由本机供给」——CSS 里的相对字体 URL 仍按**原始 CDN 地址**解析 ⇒ 对卡片页（cardassets）
     * 而言那次请求是**跨源**的，而 `@font-face` 属 CORS 必需资源（CDN 平时就是靠这个头放行的）。
     * 不给头 = 字体即使 MIME 正确仍会被拒。头用 `*` 无风险：受供的都是随包公开静态资产
     * （Tailwind / js-yaml / FontAwesome），无凭据、无隐私面。
     */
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

    /** 主帧装载错误 → 激活层保罩转 Failed（边界 4：失败绝不露驻留旧页）。子资源错误忽略。 */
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