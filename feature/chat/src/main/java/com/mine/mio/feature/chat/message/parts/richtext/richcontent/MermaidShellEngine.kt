package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import android.net.Uri
import android.os.Looper
import android.os.MessageQueue
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// A 壳引擎：RichRenderEngine 的 WebView 实现，只管 mermaid（html 走 B 类直载通道）。
// 经 postWebMessage 与 assets 壳页通信、reqId 配对丢弃迟到回执；只由协调器在主线程单 worker 驱动。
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

    // 本机 WebView 是否支持桥通道；声明必须在 init 之前（Kotlin 按声明顺序初始化）。
    private var supported: Boolean = false

    init {
        // 只记能力标志不抛异常（构造期抛会让 Koin 急切构造拖垮 App 启动），真正拒绝推迟到 render()。
        supported = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        }.getOrDefault(false)
    }

    // 壳页被顶掉/实例死亡：在飞任务即刻转失败 + 下次 render 重载壳。
    fun invalidate() {
        failPending("A 壳页已失效（激活层直载顶掉 / 渲染进程重建）")
        shellLoaded = null
    }

    override suspend fun render(spec: RichRenderSpec): RichSnapshotPayload {
        // 能力门放 render 而非构造期：不支持时只让 mermaid 降级，不影响 App 启动。
        if (!supported) {
            error("此设备的 WebView 不支持 mermaid 渲染通道（WebMessageListener 缺席），该内容无法显示")
        }
        if (spec.language != "mermaid") error("html 走 B 类直载通道（T7）；本引擎只管 mermaid")
        // 首次冷启 WebView 避开正在排队的绘制/动画帧，待主线程消息队列空闲后再实例化 Chromium 内核。
        if (bound == null) awaitMainThreadIdle()
        val webView = ensureBound()
        awaitShellLoaded(webView)
        val reqId = "r${idGenerator.incrementAndGet()}"
        val (themeName, variables) = spec.themeSnapshot?.let { it.name to it.variables } ?: theme()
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
        return RichSnapshotPayload(aspectRatio = aspectRatio, svg = svg)
    }

    // 取当前实例并按需重绑（宿主重建 ⇒ 新身份 ⇒ 重挂监听 + 重载壳）。
    private fun ensureBound(): WebView {
        val current = webViewProvider()
        if (current !== bound) {
            failPending("WebView 实例已更换（宿主重建）")
            bound = current
            shellLoaded = null
            WebViewCompat.addWebMessageListener(current, "mio", setOf(SHELL_ORIGIN), listener)
        }
        return current
    }

    // 壳就绪等待：首任务 loadUrl + 等 shell-ready 回执；失败/超时由协调器截止线兜底。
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

    private suspend fun awaitMainThreadIdle() {
        val queue = runCatching { Looper.myQueue() }.getOrNull() ?: return
        withTimeoutOrNull(COLD_WEBVIEW_IDLE_WAIT_MS) {
            suspendCancellableCoroutine { cont ->
                val handler = MessageQueue.IdleHandler {
                    if (cont.isActive) cont.resume(Unit)
                    false
                }
                queue.addIdleHandler(handler)
                cont.invokeOnCancellation { runCatching { queue.removeIdleHandler(handler) } }
            }
        }
    }

    private companion object {
        const val SHELL_URL = "https://appassets.androidplatform.net/assets/richcontent/mermaid-shell.html"
        const val SHELL_ORIGIN = "https://appassets.androidplatform.net"
        const val DEFAULT_ASPECT = 4f / 3f
        const val COLD_WEBVIEW_IDLE_WAIT_MS = 250L
    }
}
