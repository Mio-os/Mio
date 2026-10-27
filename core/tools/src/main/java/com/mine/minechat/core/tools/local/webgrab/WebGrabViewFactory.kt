package com.mine.minechat.core.tools.local.webgrab

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.mine.minechat.core.model.log.MineLog

/**
 * 抓取用 WebView 的**建视图与销毁**（纯接线，无抓取状态机逻辑）。
 *
 * 建视图三件事，缺任一都会让抓取失败或崩溃：
 *  1. **显式 `MATCH_PARENT` 布局参数** + 手动 `measure/layout`（[layoutViewport]）——
 *     detached 视图没有它，Chromium 会把排版视口高填成 0，懒加载站点直接抓空；
 *  2. **真实 UA**（只剥 `; wv`）——伪造版本号会与 Chromium 自动发的 `Sec-CH-UA` 矛盾，
 *     那是 WAF 眼里最硬的 bot 信号（真机实证：自带浏览器能开、只有本工具 429）；
 *  3. **渲染进程死亡必须返回 true**——否则系统把整个 App 判为崩溃。
 */
internal object WebGrabViewFactory {

    /** 回调：页面生命周期事件都回给会话状态机处理。 */
    interface Events {
        fun onPageFinished(view: WebView)
        fun onHttpError(view: WebView, status: Int)
        fun onLoadError(view: WebView, description: String, code: Int)
        fun onProcessGone(view: WebView, crashed: Boolean)
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, events: Events): WebView {
        val view = WebView(context)
        view.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            // 真实 UA：伪造版本号会与 client hints 矛盾，是 429 的直接成因
            userAgentString = WebGrabHeaders.normalizeUserAgent(WebSettings.getDefaultUserAgent(context))
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            // 只为取文本：不加载图片/媒体，显著降低渲染进程内存（大页面闪退的主因）
            loadsImagesAutomatically = false
            blockNetworkImage = true
            mediaPlaybackRequiresUserGesture = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
            saveFormData = false
            // 不强制 NO_CACHE：真实访客会带缓存头，预热拿到的 cookie/资源也应当可用
            cacheMode = WebSettings.LOAD_DEFAULT
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, u: String?) = events.onPageFinished(v)

            override fun onReceivedHttpError(
                v: WebView,
                req: WebResourceRequest,
                resp: WebResourceResponse?,
            ) {
                if (!req.isForMainFrame) return
                events.onHttpError(v, resp?.statusCode ?: 0)
            }

            override fun onReceivedError(v: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (!req.isForMainFrame) return
                events.onLoadError(v, err.description?.toString() ?: "未知错误", err.errorCode)
            }

            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail?): Boolean {
                events.onProcessGone(v, detail?.didCrash() == true)
                // 必须返回 true：否则系统把整个 App 判为崩溃
                return true
            }
        }
        layoutViewport(view, context)
        return view
    }

    /**
     * 给 detached 视图造排版视口：宽度 = 屏幕宽，高度 = 3 屏。
     * 懒加载 / IntersectionObserver 要有「可见区域」才会请求后续内容。
     */
    fun layoutViewport(view: WebView, context: Context) {
        val dm = context.resources.displayMetrics
        val w = if (dm.widthPixels > 0) dm.widthPixels else WebGrabEngine.DEFAULT_VIEWPORT_W
        val h = (w * WebGrabEngine.VIEWPORT_ASPECT).toInt()
            .coerceAtLeast(WebGrabEngine.DEFAULT_VIEWPORT_H)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, w, h)
    }

    /** 彻底销毁：先摘回调再 destroy，销毁后迟到的回调就不会打到已亡对象上。 */
    fun destroy(view: WebView) {
        try {
            (view.parent as? ViewGroup)?.removeView(view)
        } catch (_: Throwable) {
        }
        try {
            view.stopLoading()
            // Kotlin 侧 WebViewClient 是非空类型，只能换成空实现，不能置 null
            view.webViewClient = WebViewClient()
            view.clearHistory()
            view.destroy()
        } catch (e: Throwable) {
            MineLog.w("WebGrab", "销毁 WebView 失败：${e.message}")
        }
    }
}
