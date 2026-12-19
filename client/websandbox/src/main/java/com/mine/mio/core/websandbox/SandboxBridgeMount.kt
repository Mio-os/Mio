package com.mine.mio.core.websandbox

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 纯 JVM 可测的挂载槽：按引用身份精确校验 detach(expected)，防止旧 WebView 的 onDispose 误拆新 WebView 桥监听。
internal class SandboxMountSlot<T : Any> {
    var current: T? = null
        private set

    fun attach(target: T, detachCurrent: (T) -> Unit, attachNext: (T) -> Unit) {
        if (target === current) return
        detach(expected = null, detachCurrent = detachCurrent)
        attachNext(target)
        current = target
    }

    fun detach(expected: T? = null, detachCurrent: (T) -> Unit): Boolean {
        val active = current ?: return false
        if (expected != null && active !== expected) return false
        detachCurrent(active)
        current = null
        return true
    }
}

// 原始 WebMessageListener 挂载器：供自定义协议（如 MCP Apps JSON-RPC 2.0）复用统一的 Origin 门与幂等挂载生命周期。
class SandboxMessageMount(
    private val objectName: String,
    private val allowedOriginRules: Set<String>,
    private val onMessage: (data: String, sourceOrigin: Uri, isMainFrame: Boolean, reply: (String) -> Unit) -> Unit,
    private val logTag: String = "SandboxBridge",
) {
    private val slot = SandboxMountSlot<WebView>()

    private val listener = WebViewCompat.WebMessageListener { _, message: WebMessageCompat, origin: Uri, main: Boolean, replyProxy: JavaScriptReplyProxy ->
        val text = message.data ?: return@WebMessageListener
        onMessage(text, origin, main) { payload ->
            runCatching { replyProxy.postMessage(payload) }
                .onFailure { MineLog.w(logTag, "桥回执投递失败（页面已离开）：${it.message}") }
        }
    }

    fun attach(webView: WebView) {
        slot.attach(
            target = webView,
            detachCurrent = ::removeListenerSafely,
            attachNext = { view ->
                check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    "WebView 不支持 WebMessageListener（沙箱桥通道前提）"
                }
                WebViewCompat.addWebMessageListener(view, objectName, allowedOriginRules, listener)
            },
        )
    }

    fun detach(expected: WebView? = null) {
        slot.detach(expected = expected, detachCurrent = ::removeListenerSafely)
    }

    private fun removeListenerSafely(view: WebView) {
        runCatching { WebViewCompat.removeWebMessageListener(view, objectName) }
            .onFailure { MineLog.w(logTag, "卸载 WebMessageListener 失败（object=$objectName）：${it.message}") }
    }
}

// 命令分发桥挂载器：把 SandboxBridgeDispatcher 挂到 WebView 的注入对象（默认 mioBridge），按 reqId 异步编解码回执。
class SandboxBridgeMount(
    private val scope: CoroutineScope,
    private val dispatcher: SandboxBridgeDispatcher,
    allowedOriginRules: Set<String>,
    objectName: String = DEFAULT_BRIDGE_OBJECT,
    private val logTag: String = "SandboxBridgeMount",
) {
    private val rawMount = SandboxMessageMount(
        objectName = objectName,
        allowedOriginRules = allowedOriginRules,
        logTag = logTag,
        onMessage = { text, _, isMainFrame, reply ->
            handleMessage(text = text, isMainFrame = isMainFrame, reply = reply)
        },
    )

    internal fun handleMessage(
        text: String,
        isMainFrame: Boolean,
        reply: (String) -> Unit,
    ): Boolean {
        if (!isMainFrame) {
            MineLog.w(logTag, "拒绝来自非主帧 iframe 的桥消息")
            return false
        }
        val call = SandboxBridgeProtocol.decodeCall(text)
        if (call == null) {
            reply(
                SandboxBridgeProtocol.encodeReplyError(
                    SandboxBridgeProtocol.peekReqId(text),
                    SandboxBridgeProtocol.ErrorCode.MALFORMED,
                    "桥消息不是合法的 bridge-call JSON（kind/reqId/cmd 必填）",
                ),
            )
            return true
        }
        scope.launch {
            val payload = when (val outcome = dispatcher.dispatch(call.cmd, call.args)) {
                is SandboxBridgeDispatcher.Outcome.Ok ->
                    SandboxBridgeProtocol.encodeReplyOk(call.reqId, outcome.result)
                is SandboxBridgeDispatcher.Outcome.Err ->
                    SandboxBridgeProtocol.encodeReplyError(call.reqId, outcome.code, outcome.reason)
            }
            reply(payload)
        }
        return true
    }

    fun attach(webView: WebView) = rawMount.attach(webView)

    fun detach(expected: WebView? = null) = rawMount.detach(expected)

    companion object {
        const val DEFAULT_BRIDGE_OBJECT = "mioBridge"
    }
}
