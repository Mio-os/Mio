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
 * 桥上下文（B 激活期由宿主钉入）：**写目标钉面板所属消息**——激活请求自带 messageId，
 * 命令处理器据此裁定写回楼层（防串楼层）；页面/实例亡 = 上下文随清。
 */
internal data class RichBridgeContext(
    val messageId: String,
)

/**
 * **桥的 WebView 传输面**（台账 T12，2026-10-10 二轮裁定：桥公用）：
 * 把 [RichBridgeDispatcher] 挂到 WebView 实例的 `minechatBridge` 注入对象上（WebMessageListener，
 * 非 addJavascriptInterface——D13 载体唯一性裁定），并把分发结局按 reqId 编码回执。
 *
 * ## origin 门（2026-10-10 真机修订）
 * 规则由构造方传入（宿主 = **壳域 + 卡片域**白名单——卡片自壳域迁入独立卡片域后同步放行；
 * **这不是漏洞而是功能**，安全边界 = 命令白名单 + 无通用原生桥，
 * 见 [RichContentAssetMap] KDoc）。**真机实证**：about:blank
 * 空源页（loadDataWithBaseURL 直载）对象会被注入但**消息永不投递**——B 激活页因此改走
 * appassets 虚拟路径（宿主拦截器内存直供，D10 不出网不落盘）。桥安全边界 = origin 真源门 +
 * 命令白名单（[RichBridgeDispatcher.dispatch]）+ 作用域裁定 + 写目标钉楼层（命令处理器自持），
 * 回执走 [JavaScriptReplyProxy.postMessage]（直达发消息的帧；页面已离开 = 静默失败记日志）。
 * **JS 侧收信口（真机实证钉死）**：`minechatBridge.onmessage` 回调、载荷 event 形（`e.data` =
 * 回执 JSON 串）；window "message" 事件**不达**（那是 postWebMessage 的送达语义——面板双挂
 * 无害，回执以对象回调为准）。
 *
 * ## 挂载纪律（§3.6）
 * 只在**激活层 B 分支**挂（acquire 内 attach，先于 load ⇒ 页面脚本起来时注入对象已在；幂等）；
 * 快照渲染期**不挂**（快照 = 只读投影）；dismiss 即卸。
 *
 * 线程：onPostMessage 在主线程回调 → 宿主 scope（Main.immediate）协程分发（repo 挂起 IO）→
 * 回执仍回主线程投递。
 */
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

    /** 挂载（幂等：同一实例二连挂 = 直接过；换实例 = 先卸再挂）。 */
    fun attach(webView: WebView) {
        if (webView === attached) return
        detach()
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            "WebView 不支持 WebMessageListener（桥通道前提，与 A 壳同门槛）"
        }
        WebViewCompat.addWebMessageListener(webView, BRIDGE_OBJECT, allowedOriginRules, listener)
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
