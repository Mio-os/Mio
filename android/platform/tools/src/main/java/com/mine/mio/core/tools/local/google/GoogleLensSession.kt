package com.mine.mio.core.tools.local.google

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.WebView
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.tools.local.webgrab.GrabOutcome
import com.mine.mio.core.tools.local.webgrab.WebGrabEngine
import com.mine.mio.core.tools.local.webgrab.WebGrabHeaders
import com.mine.mio.core.tools.local.webgrab.WebGrabJsUnescape
import com.mine.mio.core.tools.local.webgrab.WebGrabScript
import com.mine.mio.core.tools.local.webgrab.WebGrabViewFactory
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock

// Lens 本地图上传会话（全在主线程推进，同 WebGrabSession 纪律）：
// 开 images.google.com → 判稳 → 分块注入 base64 → DataTransfer 喂 input.files 派发 change
// → 等结果页导航 → 判稳 → Lens 抽取 → 分块读回 → 销毁。
// 不走 onShowFileChooser：纯 JS DataTransfer 即可喂文件，无需 WebChromeClient 与系统选择器。
// 终态唯一：finished 置位后所有迟到回调一律丢弃。
internal class GoogleLensSession(
    private val appContext: Context,
    private val main: Handler,
    private val imageBytes: ByteArray,
    private val cont: CancellableContinuation<GrabOutcome>,
) : WebGrabViewFactory.Events {

    private var webView: WebView? = null
    private var finished = false

    // 阶段守卫：首页判稳只认第一次；上传派发后下一次 onPageFinished = 结果页。
    private var homeSettleStarted = false
    private var uploadDispatched = false
    private var resultSettleStarted = false

    // 判稳状态（同 WebGrabSession：连续两次正文长度不变即稳）。
    private var lastLen = -1
    private var pollRounds = 0

    // 相机按钮只补点一次。
    private var cameraRetried = false

    private val loadTimeout = Runnable {
        finishFail("Lens 识别超时（${TIMEOUT_MS / 1000}s）：页面没有返回结果，可稍后重试或改用图片 URL")
    }

    // 上传派发后的导航等待（Lens 结果页跳转）。
    private val navTimeout = Runnable {
        finishFail("Lens 上传后未跳转到结果页（页面改版或网络异常），建议改用公网图片 URL")
    }
    private var pendingStep: Runnable? = null

    fun start() {
        if (finished) return
        if (imageBytes.size > MAX_IMAGE_BYTES) {
            finishFail("图片过大（${imageBytes.size / 1024 / 1024}MB > ${MAX_IMAGE_BYTES / 1024 / 1024}MB 上限）")
            return
        }
        val view = try {
            WebGrabViewFactory.create(appContext, this).also { webView = it }
        } catch (e: Throwable) {
            finishFail("无法创建 WebView：${e.message}")
            return
        }
        main.postDelayed(loadTimeout, TIMEOUT_MS)
        try {
            view.loadUrl(GoogleUrl.LENS_HOME_URL, WebGrabHeaders.headersFor(GoogleUrl.LENS_HOME_URL))
        } catch (e: Throwable) {
            finishFail("无法加载该地址：${e.message}")
        }
    }

    override fun onPageFinished(view: WebView) {
        if (finished || view !== webView) return
        if (uploadDispatched) {
            // 结果页（上传后的导航）
            if (resultSettleStarted) return
            resultSettleStarted = true
            main.removeCallbacks(navTimeout)
            WebGrabViewFactory.layoutViewport(view, appContext)
            view.evaluateJavascript(WebGrabScript.forceVisible(), null)
            awaitSettled(view, home = false)
            return
        }
        // 首页：consent 兜底点击 + 判稳后上传
        if (homeSettleStarted) return
        homeSettleStarted = true
        view.evaluateJavascript(GoogleScript.consentDismiss(), null)
        WebGrabViewFactory.layoutViewport(view, appContext)
        view.evaluateJavascript(WebGrabScript.forceVisible(), null)
        awaitSettled(view, home = true)
    }

    override fun onHttpError(view: WebView, status: Int) {
        if (finished || view !== webView) return
        if (WebGrabHeaders.isRejected(status)) {
            MineLog.w(TAG, "Lens 主文档被拒 HTTP $status")
            finishFail(WebGrabHeaders.rejectionHint(status))
        }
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

    // 渲染稳定等待：连续两次读数相同且 >0 即开下一步；到顶轮数无论稳不稳都开。
    private fun awaitSettled(view: WebView, home: Boolean) {
        if (finished) return
        if (pollRounds >= WebGrabEngine.MAX_POLL_ROUNDS) {
            pollRounds = 0
            lastLen = -1
            if (home) beginUpload(view) else beginExtract(view)
            return
        }
        pollRounds++
        view.evaluateJavascript(WebGrabEngine.LEN_JS) { raw ->
            if (finished) return@evaluateJavascript
            val len = raw?.trim()?.toIntOrNull() ?: -1
            if (len > 0 && len == lastLen) {
                pollRounds = 0
                lastLen = -1
                if (home) beginUpload(view) else beginExtract(view)
            } else {
                lastLen = len
                scheduleStep(WebGrabEngine.POLL_INTERVAL_MS) { awaitSettled(view, home) }
            }
        }
    }

    // 分块注入 base64 → DataTransfer 派发 → 等结果页。
    private fun beginUpload(view: WebView) {
        if (finished) return
        val b64 = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
        var i = 0
        while (i < b64.length) {
            val end = minOf(i + UPLOAD_CHUNK_CHARS, b64.length)
            view.evaluateJavascript(GoogleScript.lensUploadChunk(b64.substring(i, end)), null)
            i = end
        }
        view.evaluateJavascript(GoogleScript.lensUploadDispatch()) { raw ->
            if (finished) return@evaluateJavascript
            when (decodeMarker(raw)) {
                "OK" -> {
                    uploadDispatched = true
                    main.postDelayed(navTimeout, NAV_TIMEOUT_MS)
                    // 等下一次 onPageFinished（结果页）
                }
                "NOINPUT" -> {
                    if (cameraRetried) {
                        finishFail("Lens 上传入口未找到（页面改版或区域版式不同），建议改用公网图片 URL")
                        return@evaluateJavascript
                    }
                    cameraRetried = true
                    view.evaluateJavascript(GoogleScript.lensCameraClick(), null)
                    scheduleStep(RETRY_DELAY_MS) { beginUpload(view) }
                }
                else -> finishFail("Lens 上传失败：${decodeMarker(raw)}")
            }
        }
    }

    // Lens 抽取 → 长度 → 分块读回 → 收尾。
    private fun beginExtract(view: WebView) {
        if (finished) return
        view.evaluateJavascript(GoogleScript.lens()) { raw ->
            if (finished) return@evaluateJavascript
            val len = raw?.trim()?.toLongOrNull() ?: -1L
            if (len <= 0) {
                finishOk("")
                return@evaluateJavascript
            }
            val total = len.coerceAtMost(WebGrabEngine.MAX_OUTPUT_CHARS.toLong()).toInt()
            readChunk(view, 0, total, len > WebGrabEngine.MAX_OUTPUT_CHARS, StringBuilder(minOf(total + 16, 1 shl 20)))
        }
    }

    private fun readChunk(view: WebView, offset: Int, total: Int, truncated: Boolean, sb: StringBuilder) {
        if (finished) return
        val n = minOf(WebGrabEngine.CHUNK_CHARS, total - offset)
        view.evaluateJavascript(WebGrabScript.chunk(offset, n)) { raw ->
            if (finished) return@evaluateJavascript
            if (raw == null || "null" == raw.trim()) {
                finishOk("")
                return@evaluateJavascript
            }
            sb.append(WebGrabJsUnescape.decode(raw))
            val next = offset + n
            if (next < total) {
                readChunk(view, next, total, truncated, sb)
            } else {
                view.evaluateJavascript(WebGrabScript.release(), null)
                finishOk(sb.toString())
            }
        }
    }

    private fun decodeMarker(raw: String?): String {
        val s = raw?.let { WebGrabJsUnescape.decode(it) }?.trim() ?: ""
        return s.ifBlank { "ERR:EMPTY" }
    }

    fun abort() {
        if (finished) return
        finished = true
        clearTimers()
        webView?.let { WebGrabViewFactory.destroy(it) }
        webView = null
        if (cont.isActive) cont.cancel()
    }

    private fun finishOk(text: String) {
        if (finished) return
        finished = true
        clearTimers()
        val finalUrl = webView?.url ?: GoogleUrl.LENS_HOME_URL
        releaseView()
        if (cont.isActive) cont.resumeWith(Result.success(GrabOutcome.Ok(text, finalUrl, false)))
    }

    private fun finishFail(message: String) {
        if (finished) return
        finished = true
        clearTimers()
        releaseView()
        if (cont.isActive) cont.resumeWith(Result.success(GrabOutcome.Fail(message)))
    }

    private fun scheduleStep(delayMs: Long, action: () -> Unit) {
        pendingStep?.let { main.removeCallbacks(it) }
        val step = Runnable {
            pendingStep = null
            action()
        }
        pendingStep = step
        main.postDelayed(step, delayMs)
    }

    private fun clearTimers() {
        main.removeCallbacks(loadTimeout)
        main.removeCallbacks(navTimeout)
        pendingStep?.let { main.removeCallbacks(it) }
        pendingStep = null
    }

    private fun releaseView() {
        webView?.let { WebGrabViewFactory.destroy(it) }
        webView = null
    }

    private companion object {
        const val TAG = "GoogleLens"

        // Lens 全链更长（首页 + 上传 + 结果页渲染），总超时 60s。
        const val TIMEOUT_MS = 60_000L

        // 上传派发后等结果页导航的上限。
        const val NAV_TIMEOUT_MS = 20_000L

        // 相机按钮点击后重试上传的间隔。
        const val RETRY_DELAY_MS = 1_500L

        // base64 分块注入：单块 64K 字符。
        const val UPLOAD_CHUNK_CHARS = 64_000

        // 图片上限：8MB（base64 后 ~10.7M 字符 ≈ 168 块）。
        const val MAX_IMAGE_BYTES = 8 * 1024 * 1024
    }
}

// Lens 上传引擎面：与 WebGrab 同一把共享串行闸（渲染进程内存安全跨组成立）。
internal object GoogleLensUploader {
    suspend fun uploadAndExtract(appContext: Context, imageBytes: ByteArray): GrabOutcome =
        WebGrabEngine.SHARED_GATE.withLock {
            suspendCancellableCoroutine { cont ->
                val main = Handler(Looper.getMainLooper())
                val session = GoogleLensSession(appContext, main, imageBytes, cont)
                cont.invokeOnCancellation { main.post { session.abort() } }
                main.post { session.start() }
            }
        }
}
