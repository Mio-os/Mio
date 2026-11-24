package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.McpAppResource
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.McpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

// McpToolRegistry 实现：按 serverId 持有 client/session/工具缓存（支持 2026-07-28 ttlMs 缓存过期），
// 暴露连接状态流与协议/鉴权诊断流。
class McpToolRegistryImpl(
    base: OkHttpClient,
    private val settings: ToolSettingsRepository,
    private val oauth: McpOAuthCoordinator = McpOAuthCoordinator.Noop,
    private val imageOutDir: File? = null,
    private val backgroundTasks: McpBackgroundTaskManager? = null,
) : McpToolRegistry {

    private data class CachedTools(
        val signature: String,
        val tools: List<Tool>,
        val expiresAtMs: Long? = null,
    ) {
        fun isExpired(nowMs: Long): Boolean = expiresAtMs != null && nowMs >= expiresAtMs
    }

    private data class ClientEntry(val signature: String, val client: McpClient)

    // 共享连接池；读超时 0 给旧式 SSE 长连接用，HTTP POST 超时由 McpClient 打到 Call.timeout()。
    private val http = base.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    private val clients = ConcurrentHashMap<String, ClientEntry>()
    private val toolsCache = ConcurrentHashMap<String, CachedTools>()

    private val _connectionStates = MutableStateFlow<Map<String, McpConnectionState>>(emptyMap())
    override val connectionStates: StateFlow<Map<String, McpConnectionState>> = _connectionStates.asStateFlow()

    private val _serverStatuses = MutableStateFlow<Map<String, McpServerStatus>>(emptyMap())
    override val serverStatuses: StateFlow<Map<String, McpServerStatus>> = _serverStatuses.asStateFlow()

    override suspend fun listTools(server: McpServer): List<Tool> {
        val now = System.currentTimeMillis()
        val sig = server.connectionSignature()
        toolsCache[server.id]?.takeIf { it.signature == sig && !it.isExpired(now) }?.let { return it.tools }
        val client = clientFor(server)
        try {
            val snapshot = client.listTools()
            val supportsBg = backgroundTasks != null && snapshot.status.supportsTasks
            // visibility=["app"] 的工具仅向 MCP App 页面开放，不暴露给模型工具清单。
            val tools = snapshot.tools
                .filter { it.mcpUi?.visibleToModel != false }
                .map { McpTool(client, it, supportsBackgroundTask = supportsBg) }
            val expiresAt = snapshot.ttlMs?.let { now + it }
            toolsCache[server.id] = CachedTools(sig, tools, expiresAt)
            _serverStatuses.update { it + (server.id to snapshot.status) }
            return tools
        } catch (e: Exception) {
            val status = if (e is McpException && e.isAuthRequired) {
                McpServerStatus(authRequired = true, authChallenge = e.wwwAuthenticate, errorMessage = e.message)
            } else {
                client.status.copy(errorMessage = e.message ?: "连接失败")
            }
            _serverStatuses.update { it + (server.id to status) }
            throw e
        }
    }

    private fun clientFor(server: McpServer): McpClient {
        val sig = server.connectionSignature()
        val existing = clients[server.id]
        if (existing != null && existing.signature == sig) return existing.client
        val created = ClientEntry(sig, McpClient(http, json, server, longTaskOf(server.id), oauth, imageOutDir, backgroundTasks))
        clients.put(server.id, created)?.client?.close()
        toolsCache.remove(server.id)
        return created.client
    }

    private fun McpServer.connectionSignature(): String =
        "${transport.name}\u0000$url\u0000$command\u0000${args.joinToString("\u0001")}\u0000$headersJson"

    override suspend fun readResource(server: McpServer, uri: String): McpAppResource =
        clientFor(server).readResource(uri)

    override suspend fun callAppTool(server: McpServer, name: String, arguments: JsonObject): JsonElement =
        clientFor(server).callToolRaw(name, arguments)

    private fun longTaskOf(serverId: String): suspend () -> Boolean =
        { serverId in settings.mcpLongTaskServerIds.first() }

    override fun cachedTools(): List<Tool> = toolsCache.values.flatMap { it.tools }

    override fun cachedToolCounts(): Map<String, Int> = toolsCache.mapValues { it.value.tools.size }

    override suspend fun check(server: McpServer) {
        _connectionStates.update { it + (server.id to McpConnectionState.Checking) }
        if (server.url.isBlank()) {
            invalidate(server.id)
            _connectionStates.update { it + (server.id to McpConnectionState.Failed) }
            _serverStatuses.update { it + (server.id to McpServerStatus(errorMessage = "请填写服务器地址")) }
            return
        }
        try {
            listTools(server)
            _connectionStates.update { it + (server.id to McpConnectionState.Connected) }
        } catch (e: Exception) {
            val lastStatus = _serverStatuses.value[server.id]
            invalidate(server.id)
            _connectionStates.update { it + (server.id to McpConnectionState.Failed) }
            if (lastStatus != null) {
                _serverStatuses.update { it + (server.id to lastStatus) }
            }
        }
    }

    // 供 UI 发起 OAuth 时携带上次 401 响应的 WWW-Authenticate 头（若有）。
    internal fun lastWwwAuthenticate(serverId: String): String? = clients[serverId]?.client?.lastWwwAuthenticate

    override fun invalidate(serverId: String) {
        clients.remove(serverId)?.client?.close()
        toolsCache.remove(serverId)
        _connectionStates.update { it - serverId }
        _serverStatuses.update { it - serverId }
    }
}
