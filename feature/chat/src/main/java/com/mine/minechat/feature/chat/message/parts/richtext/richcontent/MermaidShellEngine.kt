package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * A 壳引擎（mermaid）：[RichRenderEngine] 的 WebView 实现——**只管 mermaid**（html 走 T7 B 类直载通道，
 * 在本引擎上会得到明确错误 ⇒ 协调器记 Failed ⇒ 降级源码卡）。
 *
 * ## 协议与生命周期（方案 §3.4 / D9）
 * - 壳页 = `assets/richcontent/mermaid-shell.html`（app 自写可信页，WebViewAssetLoader 的 appassets 域加载；
 *   **WebView 的 webViewClient/asset-loader 装配归宿主〔T6〕**——本引擎只依赖 loadUrl 后的壳在位）；
 * - 请求 = `WebViewCompat.postWebMessage`（宿主→壳 window message）；回执 = 壳经注入对象
 *   `minechat.postMessage`（壳→宿主 WebMessageListener）——**零 addJavascriptInterface、零字符串拼接注入**；
 * - reqId 配对：作废/超时后迟到的回执按未知 reqId 丢弃（引擎侧第二道闸，协调器代次护栏之外）；
 * - 壳加载即报 `shell-ready`（首次 render 触发 loadUrl + 等就绪——D11 惰性预热）。
 *
 * ## 实例更换与失效（T6 宿主契约）
 * - [webViewProvider] 每次取**当前**实例（宿主惰性建/崩溃重建）——身份比对不同 ⇒ 重绑监听 + 重载壳；
 * - [invalidate] = 壳页已不在（激活层/B 类直载顶掉、渲染进程崩溃）：**在飞任务即刻转失败**
 *   （resumeWithException ⇒ 协调器 Failed ⇒ 降级源码卡，不等截止线）+ 下次 render 重载壳。
 *
 * ## 线程与取消契约（坑点 #1/#2）
 * - **只由协调器单 worker 在主线程驱动**（宿主 scope = Main.immediate）——WebView 一切 JNI 调用在主线程；
 * - 取消 = 协作式：continuation 的 invokeOnCancellation 摘除 pending 表 ⇒ 迟到回执自然丢弃；
 *   已派发的 load/render **不可中止**（作废语义，非中止）。
 */
internal class MermaidShellEngine(
    private val webViewProvider: () -> WebView,
    private val theme: () -> Pair<String, Map<String, String>>,
) : RichRenderEngine {

    private val listener = object : WebViewCompat.WebMessageListener {
        override fun onPostMessage(
            view: WebView,
            message: WebMessageCompat,
            sourceOrigin: Uri,
            isMainFrame: Boolean,
            replyProxy: JavaScriptReplyProxy,
        ) {
            onShellReply(message.data)
        }
    }

    private val pending = mutableMapOf<String, CancellableContinuation<RichShellProtocol.ShellMessage>>()
    private var shellLoaded: CompletableDeferred<Unit>? = null
    private var bound: WebView? = null
    private val idGenerator = AtomicLong(0)

    /**
     * 本机 WebView 是否支持桥通道。**声明必须在 [init] 之前**——Kotlin 按声明顺序初始化，
     * 若定义在 init 之后，init 里的赋值会被随后的 `= false` 覆盖掉（实测即如此）。
     */
    private var supported: Boolean = false

    init {
        // ⚠ **不能在构造期 check 抛异常**：本引擎是 Koin single，App 启动时即被急切构造，
        // 构造期一抛 = 整个进程起不来（真机实证：PEFM00 的 WebView 不支持 WEB_MESSAGE_LISTENER，
        // 表现为 `Unable to create application ... WebView 不支持 WebMessageListener`，冷启动直接崩）。
        //
        // 正确语义 = **能力不足则降级**：这台设备渲染不了 mermaid，其它功能照常。
        // 故这里只记一个标志，真正的拒绝推迟到 render()（那时才真正需要壳页通道）。
        supported = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        }.getOrDefault(false)
    }

    /** 壳页被顶掉/实例死亡：在飞任务即刻转失败 + 下次 render 重载壳（重载语义，非销毁）。 */
    fun invalidate() {
        failPending("A 壳页已失效（激活层直载顶掉 / 渲染进程重建）")
        shellLoaded = null
    }

    override suspend fun render(spec: RichRenderSpec, document: String?): RichSnapshotPayload {
        // 能力门放这里而不是构造期：不支持时只让 mermaid 这块降级（可读异常由上层收容成
        // 「此图无法渲染」），不影响 App 启动与其它功能。
        if (!supported) {
            error("此设备的 WebView 不支持 mermaid 渲染通道（WebMessageListener 缺席），该内容无法显示")
        }
        if (document != null) error("mermaid 豁免定格通道（快照一屏化 D5）：SVG 矢量无交互状态可定格")
        if (spec.language != "mermaid") error("html 走 B 类直载通道（T7）；本引擎只管 mermaid")
        val webView = ensureBound()
        awaitShellLoaded(webView)
        val reqId = "r${idGenerator.incrementAndGet()}"
        val (themeName, variables) = theme()
        val request = RichShellProtocol.encodeRequest(reqId, spec.source, themeName, variables)
        val reply = suspendCancellableCoroutine { continuation ->
            pending[reqId] = continuation
            continuation.invokeOnCancellation { pending.remove(reqId) }
            WebViewCompat.postWebMessage(webView, WebMessageCompat(request), Uri.parse(SHELL_ORIGIN))
        }
        reply.error?.let { error("mermaid: $it") }
        val svg = reply.svg ?: error("mermaid: 回执无 SVG")
        val width = reply.width ?: 0
        val height = reply.height ?: 0
        val aspectRatio = if (width > 0 && height > 0) width.toFloat() / height else DEFAULT_ASPECT
        return RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Svg, aspectRatio = aspectRatio, svg = svg)
    }

    /** 取当前实例并按需重绑（宿主崩溃重建/惰性首建 ⇒ 新身份 ⇒ 重挂监听 + 重载壳；在飞旧任务已由 invalidate 转失败）。 */
    private fun ensureBound(): WebView {
        val current = webViewProvider()
        if (current !== bound) {
            failPending("WebView 实例已更换（宿主重建）")
            bound = current
            shellLoaded = null
            WebViewCompat.addWebMessageListener(current, "minechat", setOf(SHELL_ORIGIN), listener)
        }
        return current
    }

    /** 壳就绪等待：首任务 loadUrl + 等 shell-ready 回执；失败/超时由协调器截止线兜底（重载语义天然成立）。 */
    private suspend fun awaitShellLoaded(webView: WebView) {
        val loaded = shellLoaded
        if (loaded != null && loaded.isCompleted) return
        val deferred = loaded ?: CompletableDeferred<Unit>().also { shellLoaded = it }
        if (!deferred.isCompleted) {
            webView.loadUrl(SHELL_URL)
        }
        deferred.await()
    }

    private fun onShellReply(text: String?) {
        val message = text?.let { RichShellProtocol.decodeReply(it) } ?: return // 坏 JSON：丢弃不炸
        when (message.kind) {
            "shell-ready" -> shellLoaded?.complete(Unit)
            "rendered", "error" -> message.reqId?.let { pending.remove(it) }?.let { continuation ->
                if (continuation.isActive) continuation.resume(message)
            }
        }
    }

    private fun failPending(reason: String) {
        val awaiting = pending.values.toList()
        pending.clear()
        awaiting.forEach { continuation ->
            if (continuation.isActive) continuation.resumeWithException(IllegalStateException(reason))
        }
    }

    private companion object {
        const val SHELL_URL = "https://appassets.androidplatform.net/assets/richcontent/mermaid-shell.html"
        const val SHELL_ORIGIN = "https://appassets.androidplatform.net"
        const val DEFAULT_ASPECT = 4f / 3f
    }
}
