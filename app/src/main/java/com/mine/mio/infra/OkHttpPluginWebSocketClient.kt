package com.mine.mio.infra

import com.mine.mio.core.plugin.PluginWebSocketClient
import com.mine.mio.core.plugin.PluginWebSocketHandle
import com.mine.mio.core.plugin.PluginWebSocketHub
import com.mine.mio.core.plugin.PluginWebSocketListener
import com.mine.mio.core.plugin.PluginWsConnectRequest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

// 插件通用 WebSocket 客户端（app 装配面实现）：复用核心共享 OkHttpClient，
// 关闭读超时以支撑长连接，所有帧与断连事件回调至 PluginWebSocketHub。
class OkHttpPluginWebSocketClient(
    baseClient: OkHttpClient,
) : PluginWebSocketClient {

    private val wsClient: OkHttpClient = baseClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(0, TimeUnit.MILLISECONDS)
        .build()

    override fun connect(
        request: PluginWsConnectRequest,
        listener: PluginWebSocketListener,
    ): PluginWebSocketHandle {
        PluginWebSocketHub.validateWsUrl(request.url)
        val reqBuilder = Request.Builder().url(request.url)
        request.headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val socket = wsClient.newWebSocket(
            reqBuilder.build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    listener.onOpen()
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    listener.onMessage(text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    listener.onClosed(code, reason)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val detail = buildString {
                        response?.code?.let { append("HTTP $it ") }
                        append(t.message ?: t.javaClass.simpleName)
                    }.trim()
                    listener.onError(detail)
                }
            },
        )

        return object : PluginWebSocketHandle {
            override fun send(text: String): Boolean = socket.send(text)

            override fun close(code: Int, reason: String) {
                socket.close(code.coerceIn(1000, 4999), reason)
            }
        }
    }
}
