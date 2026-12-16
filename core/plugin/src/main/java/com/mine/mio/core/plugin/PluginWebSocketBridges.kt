package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginPermission
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

// WebSocket JS 权限门控桥：基于 PluginBridgeGroup 单源声明，仅当 manifest.permissions 包含 "ws" 时挂载 mio.ws。
internal object PluginWebSocketBridges {
    private val json = PluginBridgeCodec.json
    private val statusListSerializer = ListSerializer(PluginWsStatus.serializer())

    @Serializable
    private data class WsCloseArgs(
        val connectionId: String = PluginWsConnectRequest.DEFAULT_CONNECTION_ID,
        val code: Int = 1000,
        val reason: String = "",
    )

    private fun groupFor(
        pluginId: String,
        permissions: Collection<String>,
        hub: PluginWebSocketHub?,
    ): PluginBridgeGroup = PluginBridgeGroup(
        namespace = "ws",
        methods = listOf(
            PluginBridgeMethod(
                method = "connect",
                bridgeName = "__mio_ws_connect",
                permission = PluginPermission.WEBSOCKET.key,
                customJs = { b ->
                    """async (urlOrOpts, opts) => { const req = typeof urlOrOpts === "string" ? { url: urlOrOpts, headers: opts?.headers || {}, connectionId: opts?.connectionId || "default" } : (urlOrOpts || {}); return JSON.parse(await __mio_call("$b", [JSON.stringify(req)])); }"""
                },
                handler = PluginBridge { args ->
                    val req = PluginBridgeCodec.decodeRequired<PluginWsConnectRequest>(args.getOrNull(0), "mio.ws.connect")
                    val allowedDomains = PluginNetworkGuard.allowedDomainsFor(permissions, PluginPermission.WEBSOCKET.key)
                    val uri = try { java.net.URI(req.url) } catch (_: Throwable) { throw PluginException("WebSocket URL 非法：${req.url}") }
                    PluginNetworkGuard.validateTarget(uri, setOf("ws", "wss"), allowedDomains)
                    json.encodeToString(
                        PluginWsStatus.serializer(),
                        checkNotNull(hub).connect(pluginId, req.copy(allowedDomains = allowedDomains)),
                    )
                },
            ),
            PluginBridgeMethod(
                method = "send",
                bridgeName = "__mio_ws_send",
                permission = PluginPermission.WEBSOCKET.key,
                customJs = { b ->
                    """async (data, connectionId) => { const payload = typeof data === "string" ? data : JSON.stringify(data === undefined ? "" : data); return (await __mio_call("$b", [String(connectionId || "default"), payload])) === "true"; }"""
                },
                handler = PluginBridge { args ->
                    val connId = args.getOrNull(0).orEmpty()
                    val text = args.getOrNull(1).orEmpty()
                    if (checkNotNull(hub).send(pluginId, connId, text)) "true" else "false"
                },
            ),
            PluginBridgeMethod(
                method = "close",
                bridgeName = "__mio_ws_close",
                permission = PluginPermission.WEBSOCKET.key,
                customJs = { b ->
                    """async (codeOrOpts, reason, connectionId) => { const req = (codeOrOpts && typeof codeOrOpts === "object") ? codeOrOpts : { code: codeOrOpts || 1000, reason: reason || "", connectionId: connectionId || "default" }; return (await __mio_call("$b", [JSON.stringify(req)])) === "true"; }"""
                },
                handler = PluginBridge { args ->
                    val req = PluginBridgeCodec.decodeOrDefault(args.getOrNull(0), WsCloseArgs())
                    if (checkNotNull(hub).close(pluginId, req.connectionId, req.code, req.reason)) "true" else "false"
                },
            ),
            PluginBridgeMethod(
                method = "status",
                bridgeName = "__mio_ws_status",
                permission = PluginPermission.WEBSOCKET.key,
                customJs = { b ->
                    """async (connectionId) => JSON.parse(await __mio_call("$b", [String(connectionId || "default")]))"""
                },
                handler = PluginBridge { args ->
                    val connId = args.getOrNull(0).orEmpty()
                    json.encodeToString(PluginWsStatus.serializer(), checkNotNull(hub).status(pluginId, connId))
                },
            ),
            PluginBridgeMethod(
                method = "list",
                bridgeName = "__mio_ws_list",
                permission = PluginPermission.WEBSOCKET.key,
                argMode = PluginBridgeArgMode.NONE,
                handler = PluginBridge {
                    json.encodeToString(statusListSerializer, checkNotNull(hub).list(pluginId))
                },
            ),
        ),
    )

    fun forPlugin(manifest: PluginManifest, hub: PluginWebSocketHub?): Map<String, PluginBridge> =
        if (hub == null) emptyMap() else groupFor(manifest.id, manifest.permissions, hub).toBridges(manifest.permissions)

    val MIO_WS_PREAMBLE: String = groupFor("", emptyList(), null).generateJsPreamble()
}
