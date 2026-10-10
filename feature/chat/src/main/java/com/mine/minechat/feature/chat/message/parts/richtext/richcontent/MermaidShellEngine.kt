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
 * ## 线程与取消契约（坑点 #1/#2）
 * - **只由协调器单 worker 在主线程驱动**（宿主 scope = Main.immediate）——WebView 一切 JNI 调用在主线程；
 * - 取消 = 协作式：continuation 的 invokeOnCancellation 摘除 pending 表 ⇒ 迟到回执自然丢弃；
 *   已派发的 load/render **不可中止**（作废语义，非中止）；
 * - B 类直载会顶掉壳页 ⇒ [invalidateShell] 标脏，下次 render 重载（T7 接线）。
 */
internal class MermaidShellEngine(
    private val webView: WebView,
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
    private val idGenerator = AtomicLong(0)

    init {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) { "WebView 不支持 WebMessageListener（A 壳数据通道前提）" }
        WebViewCompat.addWebMessageListener(webView, "minechat", setOf(SHELL_ORIGIN), listener)
    }

    /** B 类直载顶掉壳页后标脏：下次 render 重载壳（T7 直载通道接线点）。 */
    fun invalidateShell() {
        shellLoaded = null
    }

    override suspend fun render(spec: RichRenderSpec): RichSnapshotPayload {
        if (spec.language != "mermaid") error("html 走 B 类直载通道（T7）；本引擎只管 mermaid")
        awaitShellLoaded()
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

    /** 壳就绪等待：首任务 loadUrl + 等 shell-ready 回执；失败/超时由协调器截止线兜底（重载语义天然成立）。 */
    private suspend fun awaitShellLoaded() {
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

    private companion object {
        const val SHELL_URL = "https://appassets.androidplatform.net/assets/richcontent/mermaid-shell.html"
        const val SHELL_ORIGIN = "https://appassets.androidplatform.net"
        const val DEFAULT_ASPECT = 4f / 3f
    }
}
