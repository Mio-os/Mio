package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * **桥的 WebView 传输面**（台账 T12，2026-10-10 二轮裁定：桥公用）：
 * 把 [RichBridgeDispatcher] 挂到 WebView 实例的 `minechatBridge` 注入对象上（WebMessageListener，
 * 非 addJavascriptInterface——D13 载体唯一性裁定），并把分发结局按 reqId 编码回执。
 *
 * ## 与 A 壳监听（`minechat`）的关系
 * 同一实例上两个监听器**异名共存**：A 壳 = appassets 定源；桥 = B 类直载页（about:blank 空域，
 * origin 不透明）⇒ origin 规则只能 `*`。**桥的安全边界不在 origin 门**——在命令白名单
 * （[RichBridgeDispatcher.dispatch] 首行）+ 作用域裁定 + 写目标钉楼层（[MvuBridgeCommands]），
 * 返回的也只是变量数据面。回执走 [JavaScriptReplyProxy.postMessage]（直达发消息的帧，免回帖
 * origin 猜测；页面已离开 = 静默失败记日志）。
 *
 * ## 挂载纪律（§3.6）
 * 只在**激活层 B 分支**挂（requestActivation 时 attach，先于 acquire 的 load ⇒ 页面脚本起来时
 * 注入对象已在）；快照渲染期**不挂**（快照 = 只读投影）；dismiss 即卸。
 *
 * 线程：onPostMessage 在主线程回调 → 宿主 scope（Main.immediate）协程分发（repo 挂起 IO）→
 * 回执仍回主线程投递。**未实测项**：真机 E2E（装机通道故障，见台账 T12 记录）。
 */
internal class RichBridgeMount(
    private val scope: CoroutineScope,
    private val dispatcher: RichBridgeDispatcher,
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

    /** 挂载（幂等：同一实例二连挂 = 直接过；换实例 = 先卸再挂）。 */
    fun attach(webView: WebView) {
        if (webView === attached) return
        detach()
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            "WebView 不支持 WebMessageListener（桥通道前提，与 A 壳同门槛）"
        }
        WebViewCompat.addWebMessageListener(webView, BRIDGE_OBJECT, setOf("*"), listener)
        attached = webView
    }

    /** 卸载（幂等；实例销毁路径可不卸——view 已死，remove 失败被吞）。 */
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
