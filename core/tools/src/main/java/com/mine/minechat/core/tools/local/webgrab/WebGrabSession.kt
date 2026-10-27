package com.mine.minechat.core.tools.local.webgrab

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellableContinuation
import kotlin.coroutines.resume

/**
 * 单次抓取的状态机（**全在主线程推进**，由 [WebGrabEngine] 的 Handler 串行派发）。
 *
 * 生命周期：`start()` → WebView 建好并 loadUrl → `onPageFinished` → 轮询判稳 →
 * 注入脚本 → 分块读回 → `finishOk` / `finishFail` → `destroyView()`。
 *
 * 终态唯一：`finished` 一旦置位，所有迟到回调（超时、页面事件、JS 回执）一律丢弃——
 * 这是「用户点停止 / 超时 / 正常完成」三条路互不覆盖的唯一保证。
 */
internal class WebGrabSession(
    private val appContext: Context,
    private val main: Handler,
    private val turndownJs: String,
    private val url: String,
    private val format: GrabFormat,
    private val cont: CancellableContinuation<GrabOutcome>,
) {
    private var webView: WebView? = null
    private var finished = false

    /** 上一轮读到的正文长度（判稳：连续两次不变即认为渲染完成）。 */
    private var lastLen = -1
    private var pollRounds = 0

    private val loadTimeout = Runnable {
        finishFail("加载超时（${WebGrabEngine.LOAD_TIMEOUT_MS / 1000}s）：页面没有返回内容")
    }

    fun start() {
        if (finished) return
        val view = try {
            createWebView()
        } catch (e: Throwable) {
            finishFail("无法创建 WebView：${e.message}")
            return
        }
        webView = view
        main.postDelayed(loadTimeout, WebGrabEngine.LOAD_TIMEOUT_MS)
        try {
            view.loadUrl(url)
        } catch (e: Throwable) {
            finishFail("无法加载该地址：${e.message}")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val view = WebView(appContext)
        view.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            userAgentString = WebGrabEngine.BROWSER_UA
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
            cacheMode = WebSettings.LOAD_NO_CACHE
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, u: String?) {
                if (finished || v !== webView) return
                // onPageFinished 常因重定向多次触发；只认第一次进入稳定等待
                if (pollRounds > 0) return
                layoutViewport(v)
                v.evaluateJavascript(WebGrabScript.forceVisible(), null)
                awaitSettled(v)
            }

            override fun onReceivedError(v: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (finished || !req.isForMainFrame) return
                finishFail("网页加载失败：${err.description}（错误码 ${err.errorCode}）")
            }

            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail?): Boolean {
                val crashed = detail?.didCrash() == true
                MineLog.w(TAG, "渲染进程消失 crashed=$crashed")
                if (v === webView) destroyView()
                finishFail(if (crashed) "网页渲染进程崩溃（页面过于复杂或内存不足）" else "网页渲染进程被系统回收")
                // 必须返回 true：否则系统把整个 App 判为崩溃
                return true
            }
        }
        layoutViewport(view)
        return view
    }

    /** 给 detached 视图造排版视口：宽度 = 屏幕宽，高度 = 3 屏（懒加载/IntersectionObserver 才有东西可见）。 */
    private fun layoutViewport(view: WebView) {
        val dm = appContext.resources.displayMetrics
        val w = if (dm.widthPixels > 0) dm.widthPixels else WebGrabEngine.DEFAULT_VIEWPORT_W
        val h = (w * WebGrabEngine.VIEWPORT_ASPECT).toInt()
            .coerceAtLeast(WebGrabEngine.DEFAULT_VIEWPORT_H)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, w, h)
    }

    /**
     * 渲染稳定等待：每 [WebGrabEngine.POLL_INTERVAL_MS] 问一次正文长度，
     * 连续两次读数相同且 >0 ⇒ 认为页面的 JS 已把内容铺完，开始抓取。
     * 静态页一上来就稳定 ⇒ 直接走，不白等。到顶轮数无论稳不稳都开抓。
     */
    private fun awaitSettled(view: WebView) {
        if (finished) return
        if (pollRounds >= WebGrabEngine.MAX_POLL_ROUNDS) {
            beginGrab(view)
            return
        }
        pollRounds++
        view.evaluateJavascript(WebGrabEngine.LEN_JS) { raw ->
            if (finished) return@evaluateJavascript
            val len = raw?.trim()?.toIntOrNull() ?: -1
            if (len > 0 && len == lastLen) {
                beginGrab(view)
            } else {
                lastLen = len
                main.postDelayed({ awaitSettled(view) }, WebGrabEngine.POLL_INTERVAL_MS)
            }
        }
    }

    /** 注入抓取脚本 → 问长度 → 分块读回 → 收尾。 */
    private fun beginGrab(view: WebView) {
        if (finished) return
        val script = try {
            when (format) {
                GrabFormat.HTML -> WebGrabScript.html()
                GrabFormat.TEXT -> WebGrabScript.text()
                GrabFormat.MARKDOWN -> WebGrabScript.markdown(turndownJs)
            }
        } catch (e: IllegalArgumentException) {
            finishFail(e.message ?: "抓取脚本不可用")
            return
        }
        view.evaluateJavascript(script) { raw ->
            if (finished) return@evaluateJavascript
            val len = raw?.trim()?.toLongOrNull() ?: -1L
            if (len <= 0) {
                finishOk("", truncated = false)
                return@evaluateJavascript
            }
            val total = len.coerceAtMost(WebGrabEngine.MAX_OUTPUT_CHARS.toLong()).toInt()
            readChunk(view, 0, total, len > WebGrabEngine.MAX_OUTPUT_CHARS, StringBuilder(minOf(total + 16, 1 shl 20)))
        }
    }

    /** 分块读回：单块 [WebGrabEngine.CHUNK_CHARS]，避免一次 JNI/JSON 传几 MB 字符串。 */
    private fun readChunk(view: WebView, offset: Int, total: Int, truncated: Boolean, sb: StringBuilder) {
        if (finished) return
        val n = minOf(WebGrabEngine.CHUNK_CHARS, total - offset)
        view.evaluateJavascript(WebGrabScript.chunk(offset, n)) { raw ->
            if (finished) return@evaluateJavascript
            if (raw == null || "null" == raw.trim()) {
                // 页面在抓取过程中跳走了，buffer 没了
                finishOk("", truncated)
                return@evaluateJavascript
            }
            sb.append(WebGrabJsUnescape.decode(raw))
            val next = offset + n
            if (next < total) {
                readChunk(view, next, total, truncated, sb)
            } else {
                view.evaluateJavascript(WebGrabScript.release(), null)
                finishOk(sb.toString(), truncated)
            }
        }
    }

    /** 取消（用户点停止 / 外层协程取消）：立刻销毁实例，不留悬空渲染进程。 */
    fun abort() {
        if (finished) return
        finished = true
        main.removeCallbacks(loadTimeout)
        destroyView()
        if (cont.isActive) cont.cancel()
    }

    private fun finishOk(text: String, truncated: Boolean) {
        if (finished) return
        finished = true
        main.removeCallbacks(loadTimeout)
        val finalUrl = webView?.url ?: url
        destroyView()
        if (cont.isActive) cont.resume(GrabOutcome.Ok(text, finalUrl, truncated))
    }

    private fun finishFail(message: String) {
        if (finished) return
        finished = true
        main.removeCallbacks(loadTimeout)
        destroyView()
        if (cont.isActive) cont.resume(GrabOutcome.Fail(message))
    }

    private fun destroyView() {
        val w = webView ?: return
        webView = null
        try {
            (w.parent as? ViewGroup)?.removeView(w)
        } catch (_: Throwable) {
        }
        try {
            w.stopLoading()
            // 摘掉回调：销毁后迟到的回调就不会再打到这个对象上
            // （Kotlin 侧 WebViewClient 是非空类型，只能换成空实现，不能置 null）
            w.webViewClient = WebViewClient()
            w.clearHistory()
            w.destroy()
        } catch (e: Throwable) {
            MineLog.w(TAG, "销毁 WebView 失败：${e.message}")
        }
    }

    private companion object {
        const val TAG = "WebGrab"
    }
}
