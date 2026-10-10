package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.Choreographer
import android.view.View
import android.webkit.WebView
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * B 类**直载引擎**（html；[RichRenderEngine] 的 WebView 实现——**不预清洗**，渲染即原样文档语义，
 * 坑点 #11）：
 *
 * ## 流程（方案 §3.4「B 类快照管线」）
 * 1. **资源帽**（[RichHtmlGuard]，D10）：超帽 ⇒ 明确错误 ⇒ 协调器 Failed ⇒ 降级源码卡；
 * 2. `onDirectLoad`（宿主接 = mermaid 引擎 invalidate——**直载顶壳宣告**：A 壳在飞任务即刻转失败，
 *    下次 A 渲染重载壳）；
 * 3. `loadDataWithBaseURL(about:blank)`（D10 自建空域——**无桥**：minechat 注入对象按 origin 只绑
 *    appassets 域，B 页拿不到；file/content 四关 + 网络拦截归宿主 client）；
 * 4. **首帧稳定**（D12）：onPageFinished → `document.readyState` 查全 complete → 双动画帧
 *    （宿主侧 postOnAnimation×2 = rAF 双帧的桥外等价）；
 * 5. **截帧**（D11/D12）：主线程 JNI 派发（measure/layout + 软件画布 draw；CSS 像素 ×density =
 *    设备像素采样）；**PNG 编码后台线程**；位图最长边帽 4096（坑点 #12——超帽长文档截首区）。
 *
 * ## 生命周期与线程
 * - 协调器单 worker 主线程驱动（同 [MermaidShellEngine] 契约）；onPageFinished 由宿主 client 路由进来；
 * - 取消 = 协作式：摘除挂起回调 ⇒ 迟到回执自然丢弃（作废语义）；已派发的 load 不可中止；
 * - [invalidate] = 实例死亡/壳被顶：在飞任务即刻转失败（不等 15s 截止线）。
 */
internal class RichHtmlDirectEngine(
    private val webViewProvider: () -> WebView,
    private val onDirectLoad: () -> Unit,
) : RichRenderEngine {

    /** 挂起中的页完成回调（单飞——协调器串行保证一次只有一个 B 渲染在途）。 */
    private var pageFinished: CancellableContinuation<Unit>? = null

    /** 宿主 client 的 onPageFinished 路由入口（主线程）。 */
    fun onPageFinished(url: String) {
        if (url == BLANK_BASE) pageFinished?.let { if (it.isActive) it.resume(Unit) }
    }

    /** 实例死亡/壳被顶：在飞转失败（同 [MermaidShellEngine.invalidate] 语义）。 */
    fun invalidate() {
        pageFinished?.let { if (it.isActive) it.resumeWithException(IllegalStateException("B 直载实例失效")) }
        pageFinished = null
    }

    override suspend fun render(spec: RichRenderSpec): RichSnapshotPayload = withContext(Dispatchers.Main) {
        // ⚠ withContext(Dispatchers.Main)（非 immediate）：管线每步挂起恢复都经 looper 队列出栈再入
        // ——宿主 scope 是 Main.immediate，恢复=内联合进 chromium 回调栈（onPageFinished/帧回调里
        // 再 measure/layout = 重入，光栅空产出，真机实证 2026-10-10）。一步 dispatch 隔离即治。
        if (spec.language != "html") error("本引擎只管 html（B 类直载）；mermaid 走 A 壳")
        RichHtmlGuard.rejectReason(spec.source)?.let { error("B 类超帽：$it") }
        onDirectLoad() // 顶壳宣告（宿主接线：A 壳在飞即刻转失败 + 下次 A 渲染重载）
        val webView = webViewProvider()
        webView.loadDataWithBaseURL(BLANK_BASE, spec.source, "text/html", "utf-8", null)
        awaitPageFinished()
        awaitDomComplete(webView)
        awaitTwoFrames()
        val heightPx = layoutDocument(webView, spec.widthPx) // 两遍排版：1px 量 contentHeight → 实高重排
        awaitRerasterSettle(webView) // 重排后等新帧（detached 视图光栅停在旧帧——真机实证，见类 KDoc）
        val bitmap = capture(webView, spec.widthPx, heightPx)
        val (bytes, aspect) = encode(bitmap, spec.widthPx)
        RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Raster, aspectRatio = aspect, raster = bytes)
    }

    /** onPageFinished 挂起等待（取消协作式：摘回调 ⇒ 迟到事件丢弃）。 */
    private suspend fun awaitPageFinished() = suspendCancellableCoroutine { continuation ->
        pageFinished = continuation
        continuation.invokeOnCancellation { if (pageFinished === continuation) pageFinished = null }
    }

    /** DOM ready 轮询（onPageFinished 后仍可能 interactive；brief 轮询至 complete，截止线归协调器）。 */
    private suspend fun awaitDomComplete(webView: WebView) {
        repeat(READY_POLL_LIMIT) {
            val state = evaluate(webView, "document.readyState")?.trim('"')
            if (state == "complete") return
            delay(READY_POLL_INTERVAL_MS)
        }
        error("B 类 DOM 未达 complete（onPageFinished 后 ${READY_POLL_LIMIT * READY_POLL_INTERVAL_MS}ms）")
    }

    /** 首帧稳定：双 Choreographer 帧回调（rAF 双帧的桥外等价——Choreographer 是 looper 级设施，未挂靠视图照跑；View.postOnAnimation 对 detached 视图 queued-until-attach 会饿死）。 */
    private suspend fun awaitTwoFrames() = suspendCancellableCoroutine { continuation ->
        Choreographer.getInstance().postFrameCallback {
            Choreographer.getInstance().postFrameCallback { frameTimeNanos ->
                if (continuation.isActive) continuation.resume(Unit)
            }
        }
    }

    /**
     * **重排后再光栅等待**（真机实证 2026-10-10，8ea2cba8）：detached WebView 重排后 Chromium 光栅
     * 停在旧帧，立即 draw = 空白；双帧 + evaluate 往返（激发渲染器出帧）+ 短延时后内容才在软件
     * 画布上。不做此步 = 快照全白（真机探针矩阵结论，记 方案 §6）。
     */
    private suspend fun awaitRerasterSettle(webView: WebView) {
        awaitTwoFrames()
        evaluate(webView, "1+1") // 渲染器往返：促其对新排版出帧
        delay(RERASTER_SETTLE_MS)
    }

    /** evaluateJavascript 挂起封装（主线程派发 + 挂起等回执，D11 两段式）。 */
    private suspend fun evaluate(webView: WebView, script: String): String? =
        suspendCancellableCoroutine { continuation ->
            webView.evaluateJavascript(script) { value ->
                if (continuation.isActive) continuation.resume(value)
            }
        }

    /**
     * 两遍排版（主线程）：第一遍 1px 高触发 contentHeight 上报（按目标宽回流），第二遍按实高
     * 铺满（最长边帽 4096，坑点 #12）。排版后必经 [awaitRerasterSettle] 才可画。
     */
    private fun layoutDocument(webView: WebView, widthPx: Int): Int {
        val density = webView.resources.displayMetrics.density.coerceAtLeast(1f)
        webView.measure(spec(widthPx), spec(1))
        webView.layout(0, 0, widthPx, 1)
        val documentHeight = (webView.contentHeight * density).toInt().coerceAtLeast(1)
        val heightPx = documentHeight.coerceAtMost(MAX_BITMAP_SIDE)
        webView.measure(spec(widthPx), spec(heightPx))
        webView.layout(0, 0, widthPx, heightPx)
        return heightPx
    }

    /** 截帧（主线程 = JNI 派发；CSS 像素 ×density = 设备像素采样）。前置：排版 + 再光栅等待。 */
    private fun capture(webView: WebView, widthPx: Int, heightPx: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        webView.draw(Canvas(bitmap))
        return bitmap
    }

    private fun spec(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

    /** PNG 编码后台线程（D11：主线程只留 JNI 派发；编码 IO 派离）。返回字节 + 宽高比。 */
    private suspend fun encode(bitmap: Bitmap, widthPx: Int): Pair<ByteArray, Float> =
        withContext(Dispatchers.IO) {
            val aspect = widthPx.toFloat() / bitmap.height
            val bytes = ByteArrayOutputStream().use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                stream.toByteArray()
            }
            bitmap.recycle()
            bytes to aspect
        }

    private companion object {
        const val BLANK_BASE = "about:blank" // D10 自建空域
        const val MAX_BITMAP_SIDE = 4096
        const val READY_POLL_LIMIT = 100
        const val READY_POLL_INTERVAL_MS = 50L
        const val RERASTER_SETTLE_MS = 100L // 重排后光栅稳定垫（真机实证值，见 awaitRerasterSettle）
    }
}
