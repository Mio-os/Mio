package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 桥上下文（B 激活期由宿主钉入）：写目标钉面板所属消息，防串楼层；页面/实例亡即随清。
internal data class RichBridgeContext(
    val messageId: String,
)

// 桥的 WebView 传输面：把 RichBridgeDispatcher 挂到 WebView 的 minechatBridge 注入对象
//（WebMessageListener），并把分发结局按 reqId 编码回执。
// origin 门 = 构造方传入的壳域+卡片域白名单；安全边界 = origin 门 + 命令白名单 + 写目标钉楼层。
// 只在激活层 B 分支挂载（先于 load，幂等），快照渲染期不挂；onPostMessage 主线程回调、宿主 scope 分发。
internal class RichBridgeMount(
    private val scope: CoroutineScope,
    private val dispatcher: RichBridgeDispatcher,
    private val allowedOriginRules: Set<String>,
) {
    private var attached: WebView? = null

    private val listener = object : WebViewCompat.WebMessageListener {
        override fun onPostMessage(
            view: WebView,
            message: WebMessageCompat,
            sourceOrigin: android.net.Uri,
            isMainFrame: Boolean,
            replyProxy: JavaScriptReplyProxy,
        ) {
            val text = message.data ?: return
            val call = RichBridgeProtocol.decodeCall(text)
            if (call == null) {
                runCatching {
                    replyProxy.postMessage(
                        RichBridgeProtocol.encodeReplyError(
                            RichBridgeProtocol.peekReqId(text),
                            RichBridgeProtocol.ErrorCode.MALFORMED,
                            "桥消息不是合法的 bridge-call JSON（kind/reqId/cmd 必填）",
                        ),
                    )
                }
                return
            }
            scope.launch {
                val reply = when (val outcome = dispatcher.dispatch(call.cmd, call.args)) {
                    is RichBridgeDispatcher.Outcome.Ok ->
                        RichBridgeProtocol.encodeReplyOk(call.reqId, outcome.result)
                    is RichBridgeDispatcher.Outcome.Err ->
                        RichBridgeProtocol.encodeReplyError(call.reqId, outcome.code, outcome.reason)
                }
                // 页面已离开（激活收层/实例重建）= 投递失败：记日志不炸（桥无在飞语义，不须失败传播）
                runCatching { replyProxy.postMessage(reply) }
                    .onFailure { MineLog.w(TAG, "桥回执投递失败（页面已离开）：${it.message}") }
            }
        }
    }

    // 挂载（幂等：同一实例二连挂直接过；换实例先卸再挂）。
    fun attach(webView: WebView) {
        if (webView === attached) return
        detach()
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            "WebView 不支持 WebMessageListener（桥通道前提，与 A 壳同门槛）"
        }
        WebViewCompat.addWebMessageListener(webView, BRIDGE_OBJECT, allowedOriginRules, listener)
        attached = webView
    }

    // 卸载（幂等；实例销毁路径可不卸）。
    fun detach() {
        attached?.let { view ->
            runCatching { WebViewCompat.removeWebMessageListener(view, BRIDGE_OBJECT) }
        }
        attached = null
    }

    private companion object {
        const val TAG = "RichBridgeMount"
        const val BRIDGE_OBJECT = "minechatBridge"
    }
}
