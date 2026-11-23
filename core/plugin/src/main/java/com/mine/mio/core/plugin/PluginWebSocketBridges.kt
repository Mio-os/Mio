package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginPermission
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

// WebSocket JS 权限门控桥：仅当 manifest.permissions 包含 "ws" 时挂载 mio.ws。
internal object PluginWebSocketBridges {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val statusListSerializer = ListSerializer(PluginWsStatus.serializer())

    @Serializable
    private data class WsCloseArgs(
        val connectionId: String = PluginWsConnectRequest.DEFAULT_CONNECTION_ID,
        val code: Int = 1000,
        val reason: String = "",
    )

    fun forPlugin(manifest: PluginManifest, hub: PluginWebSocketHub?): Map<String, PluginBridge> {
        if (hub == null || PluginPermission.WEBSOCKET.key !in manifest.permissions) return emptyMap()
        return mapOf(
            "__mio_ws_connect" to PluginBridge { args ->
                val raw = args.getOrNull(0).orEmpty()
                val req = try {
                    json.decodeFromString(PluginWsConnectRequest.serializer(), raw)
                } catch (e: Throwable) {
                    throw PluginException("mio.ws.connect 参数非法：${e.message ?: "JSON 错误"}")
                }
                json.encodeToString(PluginWsStatus.serializer(), hub.connect(manifest.id, req))
            },
            "__mio_ws_send" to PluginBridge { args ->
                val connId = args.getOrNull(0).orEmpty()
                val text = args.getOrNull(1).orEmpty()
                if (hub.send(manifest.id, connId, text)) "true" else "false"
            },
            "__mio_ws_close" to PluginBridge { args ->
                val raw = args.getOrNull(0).orEmpty()
                val req = if (raw.isBlank()) WsCloseArgs() else runCatching {
                    json.decodeFromString(WsCloseArgs.serializer(), raw)
                }.getOrElse { throw PluginException("mio.ws.close 参数非法：${it.message ?: "JSON 错误"}") }
                if (hub.close(manifest.id, req.connectionId, req.code, req.reason)) "true" else "false"
            },
            "__mio_ws_status" to PluginBridge { args ->
                val connId = args.getOrNull(0).orEmpty()
                json.encodeToString(PluginWsStatus.serializer(), hub.status(manifest.id, connId))
            },
            "__mio_ws_list" to PluginBridge {
                json.encodeToString(statusListSerializer, hub.list(manifest.id))
            },
        )
    }

    val MIO_WS_PREAMBLE: String = """
        if (__mio_has("__mio_ws_connect")) {
          mio.ws = {
            connect: async (urlOrOpts, opts) => {
              const req = typeof urlOrOpts === "string"
                ? { url: urlOrOpts, headers: opts?.headers || {}, connectionId: opts?.connectionId || "default" }
                : (urlOrOpts || {});
              return JSON.parse(await __mio_call("__mio_ws_connect", [JSON.stringify(req)]));
            },
            send: async (data, connectionId) => {
              const payload = typeof data === "string" ? data : JSON.stringify(data === undefined ? "" : data);
              return (await __mio_call("__mio_ws_send", [String(connectionId || "default"), payload])) === "true";
            },
            close: async (codeOrOpts, reason, connectionId) => {
              const req = (codeOrOpts && typeof codeOrOpts === "object")
                ? codeOrOpts
                : { code: codeOrOpts || 1000, reason: reason || "", connectionId: connectionId || "default" };
              return (await __mio_call("__mio_ws_close", [JSON.stringify(req)])) === "true";
            },
            status: async (connectionId) => JSON.parse(await __mio_call("__mio_ws_status", [String(connectionId || "default")])),
            list: async () => JSON.parse(await __mio_call("__mio_ws_list", []))
          };
        }
    """.trimIndent()
}
