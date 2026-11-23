package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginDirectedEvent
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginRuntimeEventTypes
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
data class PluginWsConnectRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val connectionId: String = DEFAULT_CONNECTION_ID,
) {
    companion object {
        const val DEFAULT_CONNECTION_ID = "default"
    }
}

@Serializable
data class PluginWsStatus(
    val connectionId: String,
    val state: String,
    val url: String = "",
    val lastError: String? = null,
)

// 单条托管 WebSocket 连接的控制句柄（由 app 装配面 OkHttp 或单测替身实现）。
interface PluginWebSocketHandle {
    fun send(text: String): Boolean
    fun close(code: Int = 1000, reason: String = "")
}

// 底层连接生命周期回调（由 PluginWebSocketHub 消费并转为插件定向事件）。
interface PluginWebSocketListener {
    fun onOpen()
    fun onMessage(text: String)
    fun onClosed(code: Int, reason: String)
    fun onError(message: String)
}

// 插件 WebSocket 客户端端口（纯 JVM 契约，app 注入 OkHttpPluginWebSocketClient）。
fun interface PluginWebSocketClient {
    fun connect(request: PluginWsConnectRequest, listener: PluginWebSocketListener): PluginWebSocketHandle
}

// 通用插件 WebSocket 托管中心：按 (pluginId, connectionId) 隔离长连接，
// 代次令牌防旧连接关断事件串扰新连接，停用/卸载/改配置时由宿主统一释放。
class PluginWebSocketHub(
    private val client: PluginWebSocketClient = defaultClient,
) {
    private val lock = Any()
    private val connections = LinkedHashMap<ConnKey, ConnEntry>()
    private val _events = MutableSharedFlow<PluginDirectedEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    val events: SharedFlow<PluginDirectedEvent> = _events.asSharedFlow()

    fun connect(pluginId: String, request: PluginWsConnectRequest): PluginWsStatus {
        validateWsUrl(request.url)
        val connId = normalizeConnectionId(request.connectionId)
        val key = ConnKey(pluginId, connId)
        val token = Any()
        val entry = ConnEntry(token = token, url = request.url)
        var replaced: PluginWebSocketHandle? = null

        synchronized(lock) {
            val existing = connections[key]
            if (existing == null && connections.keys.count { it.pluginId == pluginId } >= MAX_CONNECTIONS_PER_PLUGIN) {
                throw PluginException("单插件最多同时维持 $MAX_CONNECTIONS_PER_PLUGIN 条 WebSocket 连接")
            }
            replaced = existing?.handle
            connections[key] = entry
        }
        replaced?.let { runCatching { it.close(1000, "replaced") } }

        val listener = object : PluginWebSocketListener {
            override fun onOpen() {
                if (!updateIfCurrent(key, token) { state = STATE_OPEN; lastError = null }) return
                emit(pluginId, PluginRuntimeEvent(type = PluginRuntimeEventTypes.WS_OPEN, connectionId = connId))
            }

            override fun onMessage(text: String) {
                if (!isCurrent(key, token)) return
                emit(
                    pluginId,
                    PluginRuntimeEvent(
                        type = PluginRuntimeEventTypes.WS_MESSAGE,
                        connectionId = connId,
                        text = PluginBridges.truncateBody(text),
                    ),
                )
            }

            override fun onClosed(code: Int, reason: String) {
                if (!updateIfCurrent(key, token) { state = STATE_CLOSED }) return
                emit(
                    pluginId,
                    PluginRuntimeEvent(
                        type = PluginRuntimeEventTypes.WS_CLOSED,
                        connectionId = connId,
                        code = code,
                        reason = reason,
                    ),
                )
            }

            override fun onError(message: String) {
                if (!updateIfCurrent(key, token) { state = STATE_CLOSED; lastError = message }) return
                emit(
                    pluginId,
                    PluginRuntimeEvent(
                        type = PluginRuntimeEventTypes.WS_ERROR,
                        connectionId = connId,
                        error = message,
                    ),
                )
            }
        }

        val handle = try {
            client.connect(request.copy(connectionId = connId), listener)
        } catch (e: PluginException) {
            removeIfCurrent(key, token)
            throw e
        } catch (e: Throwable) {
            removeIfCurrent(key, token)
            throw PluginException("WebSocket 建连失败：${e.message ?: e.javaClass.simpleName}")
        }

        val accepted = synchronized(lock) {
            if (connections[key]?.token === token) {
                entry.handle = handle
                true
            } else {
                false
            }
        }
        if (!accepted) runCatching { handle.close(1000, "superseded") }
        return synchronized(lock) { entry.toStatus(connId) }
    }

    fun send(pluginId: String, connectionId: String, text: String): Boolean {
        if (text.length > PluginBridges.MAX_BODY_BYTES) {
            throw PluginException("WebSocket 单帧消息超过 ${PluginBridges.MAX_BODY_BYTES / 1000}K 字符上限")
        }
        val key = ConnKey(pluginId, normalizeConnectionId(connectionId))
        val handle = synchronized(lock) {
            val entry = connections[key] ?: return false
            if (entry.state != STATE_OPEN) return false
            entry.handle
        } ?: return false
        return handle.send(text)
    }

    fun close(pluginId: String, connectionId: String, code: Int = 1000, reason: String = ""): Boolean {
        val key = ConnKey(pluginId, normalizeConnectionId(connectionId))
        val removed = synchronized(lock) { connections.remove(key) } ?: return false
        runCatching { removed.handle?.close(code.coerceIn(1000, 4999), reason) }
        return true
    }

    fun closeAllForPlugin(pluginId: String) {
        val handles = synchronized(lock) {
            val keys = connections.keys.filter { it.pluginId == pluginId }
            keys.mapNotNull { connections.remove(it)?.handle }
        }
        handles.forEach { runCatching { it.close(1000, "plugin stopped") } }
    }

    fun status(pluginId: String, connectionId: String): PluginWsStatus {
        val connId = normalizeConnectionId(connectionId)
        return synchronized(lock) {
            connections[ConnKey(pluginId, connId)]?.toStatus(connId)
                ?: PluginWsStatus(connectionId = connId, state = STATE_DISCONNECTED)
        }
    }

    fun list(pluginId: String): List<PluginWsStatus> = synchronized(lock) {
        connections.entries
            .filter { it.key.pluginId == pluginId }
            .map { it.value.toStatus(it.key.connectionId) }
    }

    private fun isCurrent(key: ConnKey, token: Any): Boolean =
        synchronized(lock) { connections[key]?.token === token }

    private fun updateIfCurrent(key: ConnKey, token: Any, block: ConnEntry.() -> Unit): Boolean =
        synchronized(lock) {
            val entry = connections[key] ?: return false
            if (entry.token !== token) return false
            entry.block()
            true
        }

    private fun removeIfCurrent(key: ConnKey, token: Any) = synchronized(lock) {
        if (connections[key]?.token === token) connections.remove(key)
    }

    private fun emit(pluginId: String, event: PluginRuntimeEvent) {
        _events.tryEmit(PluginDirectedEvent(pluginId = pluginId, event = event))
    }

    private data class ConnKey(val pluginId: String, val connectionId: String)

    private class ConnEntry(
        val token: Any,
        val url: String,
        var handle: PluginWebSocketHandle? = null,
        var state: String = STATE_CONNECTING,
        var lastError: String? = null,
    ) {
        fun toStatus(connectionId: String) = PluginWsStatus(connectionId, state, url, lastError)
    }

    companion object {
        const val STATE_DISCONNECTED = "disconnected"
        const val STATE_CONNECTING = "connecting"
        const val STATE_OPEN = "open"
        const val STATE_CLOSED = "closed"
        const val MAX_CONNECTIONS_PER_PLUGIN = 4
        private const val EVENT_BUFFER_CAPACITY = 256
        private val CONN_ID_PATTERN = Regex("^[a-zA-Z0-9_-]{1,32}$")

        val defaultClient: PluginWebSocketClient = PluginWebSocketClient { _, _ ->
            throw PluginException("当前宿主未注入 WebSocket 客户端")
        }

        fun validateWsUrl(url: String): URI {
            val uri = try {
                URI(url)
            } catch (_: Throwable) {
                throw PluginException("WebSocket URL 非法：$url")
            }
            if (uri.scheme != "ws" && uri.scheme != "wss") {
                throw PluginException("WebSocket 只允许 ws/wss，拒绝：${uri.scheme ?: "无协议"}")
            }
            if (uri.host.isNullOrBlank()) throw PluginException("WebSocket URL 缺少主机名：$url")
            return uri
        }

        fun normalizeConnectionId(raw: String?): String {
            val id = raw?.trim().orEmpty().ifEmpty { PluginWsConnectRequest.DEFAULT_CONNECTION_ID }
            if (!CONN_ID_PATTERN.matches(id)) {
                throw PluginException("WebSocket connectionId 非法（仅允许字母/数字/下划线/短横线，≤32 字符）：$id")
            }
            return id
        }
    }
}
