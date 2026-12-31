package com.mine.mio.core.tools.local.webgrab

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
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.tools.webview.releaseWebView

// 抓取用 WebView 的建视图与销毁（纯接线）。
// 三件事缺一不可：MATCH_PARENT + 手动 measure/layout（detached 视口）、真实 UA（只剥 `; wv`）、
// 渲染进程死亡 onRenderProcessGone 必须返回 true。
internal object WebGrabViewFactory {

    // 回调：页面生命周期事件都回给会话状态机处理。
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
            // 真实 UA：伪造版本号会与 client hints 矛盾
            userAgentString = WebGrabHeaders.normalizeUserAgent(WebSettings.getDefaultUserAgent(context))
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            // 只为取文本：不加载图片/媒体，显著降低渲染进程内存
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
            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                val target = req.url?.toString().orEmpty()
                // 主线程仅跑零 DNS 词法与字面量 IP 校验（防 NetworkOnMainThreadException 误杀所有重定向）；
                // 完整 DNS 解析与重绑定校验由后台 I/O 线程的 shouldInterceptRequest 强制拦截。
                val blocked = WebGrabSsrfGuard.checkUrlLexical(target)
                if (blocked != null) {
                    events.onLoadError(v, blocked, -1)
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse? {
                val target = req.url?.toString().orEmpty()
                val blocked = WebGrabSsrfGuard.checkUrl(target)
                if (blocked != null) {
                    if (req.isForMainFrame) {
                        v.post { events.onLoadError(v, blocked, -1) }
                    }
                    return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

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

    // 给 detached 视图造排版视口：宽 = 屏幕宽，高 = 3 屏（懒加载要有「可见区域」才请求内容）。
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

    // 彻底销毁：先摘回调再 destroy，销毁后迟到的回调不会打到已亡对象上。
    fun destroy(view: WebView) {
        try {
            releaseWebView(view)
        } catch (e: Throwable) {
            MineLog.w("WebGrab", "销毁 WebView 失败：${e.message}")
        }
    }
}
