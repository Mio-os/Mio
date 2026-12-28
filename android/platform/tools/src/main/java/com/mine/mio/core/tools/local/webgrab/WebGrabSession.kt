package com.mine.mio.core.tools.local.webgrab

import android.content.Context
import android.os.Handler
import android.webkit.WebView
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellableContinuation
import kotlin.coroutines.resume

// 单次抓取的状态机（全在主线程推进）：start → 建 WebView → loadUrl → 判稳 → 注入脚本 → 分块读回 → 收尾销毁。
// 反爬三件：真实 UA、Referer/Accept-Language、被拒先预热站点根再重试（WebGrabRetryPolicy）。
// 终态唯一：finished 置位后所有迟到回调一律丢弃。
internal class WebGrabSession(
    private val appContext: Context,
    private val main: Handler,
    private val turndownJs: String,
    private val url: String,
    private val format: GrabFormat,
    private val cont: CancellableContinuation<GrabOutcome>,
) : WebGrabViewFactory.Events {

    private var webView: WebView? = null
    private var finished = false

    // 上一轮读到的正文长度（判稳：连续两次不变即认为渲染完成）。
    private var lastLen = -1
    private var pollRounds = 0

    // 主文档 HTTP 状态与预热重试决策（429/403/503 才重试，且只一次）。
    private val retry = WebGrabRetryPolicy(url)

    private val loadTimeout = Runnable {
        finishFail("加载超时（${WebGrabEngine.LOAD_TIMEOUT_MS / 1000}s）：页面没有返回内容")
    }
    private var pendingPoll: Runnable? = null

    fun start() {
        if (finished) return
        val view = try {
            WebGrabViewFactory.create(appContext, this).also { webView = it }
        } catch (e: Throwable) {
            finishFail("无法创建 WebView：${e.message}")
            return
        }
        main.postDelayed(loadTimeout, WebGrabEngine.LOAD_TIMEOUT_MS)
        loadTarget(view)
    }

    private fun loadTarget(view: WebView) {
        try {
            view.loadUrl(url, WebGrabHeaders.headersFor(url))
        } catch (e: Throwable) {
            finishFail("无法加载该地址：${e.message}")
        }
    }

    // WebView 事件（经 WebGrabViewFactory.Events 回调）

    override fun onPageFinished(view: WebView) {
        if (finished || view !== webView) return
        // 预热页加载完：复位状态重新取目标页（cookie 罐里已有反爬 cookie）
        if (retry.warmingUp) {
            retry.onWarmUpFinished()
            pollRounds = 0
            lastLen = -1
            loadTarget(view)
            return
        }
        // onPageFinished 常因重定向多次触发；只认第一次进入稳定等待
        if (pollRounds > 0) return
        if (rejectIfBlocked()) return
        WebGrabViewFactory.layoutViewport(view, appContext)
        view.evaluateJavascript(WebGrabScript.forceVisible(), null)
        awaitSettled(view)
    }

    override fun onHttpError(view: WebView, status: Int) {
        if (finished || view !== webView) return
        retry.onMainFrameStatus(status)
        if (WebGrabHeaders.isRejected(status)) MineLog.w(TAG, "主文档被拒 HTTP $status")
    }

    override fun onLoadError(view: WebView, description: String, code: Int) {
        if (finished || view !== webView) return
        finishFail("网页加载失败：$description（错误码 $code）")
    }

    override fun onProcessGone(view: WebView, crashed: Boolean) {
        MineLog.w(TAG, "渲染进程消失 crashed=$crashed")
        if (view === webView) webView = null
        WebGrabViewFactory.destroy(view)
        finishFail(if (crashed) "网页渲染进程崩溃（页面过于复杂或内存不足）" else "网页渲染进程被系统回收")
    }

    // 抓取流程

    // 被站点拒绝时按 WebGrabRetryPolicy 处置：预热重试一次，或如实报拒绝。
    // 返回 true = 已接管，调用方不得继续抓取。
    private fun rejectIfBlocked(): Boolean {
        val action = retry.decide()
        when (action) {
            is WebGrabRetryPolicy.Action.Proceed -> return false
            is WebGrabRetryPolicy.Action.WarmUpRetry -> {
                val view = webView
                if (view == null) {
                    finishFail(WebGrabHeaders.rejectionHint(retry.mainFrameStatus))
                    return true
                }
                MineLog.w(TAG, "首次被拒，预热后用新 cookie 重试：${action.origin}")
                view.loadUrl(action.origin, WebGrabHeaders.warmUpHeaders())
            }
            is WebGrabRetryPolicy.Action.Fail -> finishFail(action.message)
        }
        return true
    }

    // 渲染稳定等待：轮询正文长度，连续两次读数相同且 >0 即开抓；到顶轮数无论稳不稳都开抓。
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
                pendingPoll?.let { main.removeCallbacks(it) }
                val nextPoll = Runnable {
                    pendingPoll = null
                    awaitSettled(view)
                }
                pendingPoll = nextPoll
                main.postDelayed(nextPoll, WebGrabEngine.POLL_INTERVAL_MS)
            }
        }
    }

    // 注入抓取脚本 → 问长度 → 分块读回 → 收尾。
    private fun beginGrab(view: WebView) {
        if (finished) return
        val script = try {
            when (format) {
                GrabFormat.HTML -> WebGrabScript.html()
                GrabFormat.TEXT -> WebGrabScript.text()
                GrabFormat.MARKDOWN -> WebGrabScript.markdown(turndownJs)
                is GrabFormat.Custom -> format.produceJs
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

    // 分块读回：单块 WebGrabEngine.CHUNK_CHARS，避免一次 JNI/JSON 传几 MB 字符串。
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

    // 取消（用户点停止 / 外层协程取消）：立刻销毁实例，不留悬空渲染进程。
    fun abort() {
        if (finished) return
        finished = true
        clearTimers()
        webView?.let { WebGrabViewFactory.destroy(it) }
        webView = null
        if (cont.isActive) cont.cancel()
    }

    private fun finishOk(text: String, truncated: Boolean) {
        if (finished) return
        finished = true
        clearTimers()
        val finalUrl = webView?.url ?: url
        releaseView()
        if (cont.isActive) cont.resume(GrabOutcome.Ok(text, finalUrl, truncated))
    }

    private fun finishFail(message: String) {
        if (finished) return
        finished = true
        clearTimers()
        releaseView()
        if (cont.isActive) cont.resume(GrabOutcome.Fail(message))
    }

    private fun clearTimers() {
        main.removeCallbacks(loadTimeout)
        pendingPoll?.let { main.removeCallbacks(it) }
        pendingPoll = null
    }

    private fun releaseView() {
        webView?.let { WebGrabViewFactory.destroy(it) }
        webView = null
    }

    private companion object {
        const val TAG = "WebGrab"
    }
}
