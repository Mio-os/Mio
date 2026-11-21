package com.mine.minechat.core.tools.mcp

import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.McpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

// McpToolRegistry 实现：按 serverId 持有 client/session/工具缓存，提供发现、探测、缓存读取与连接状态流。
class McpToolRegistryImpl(
    base: OkHttpClient,
    private val settings: ToolSettingsRepository,
) : McpToolRegistry {

    // 从共享客户端派生（共用连接池/线程池）；读超时 0 只给 GET SSE 长连接用——POST 侧上限由 McpClient 打到 Call.timeout()。
    private val http = base.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS) // SSE 长连接，不设读超时
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    private val clients = ConcurrentHashMap<String, McpClient>()
    private val toolsCache = ConcurrentHashMap<String, List<Tool>>()

    private val _connectionStates = MutableStateFlow<Map<String, McpConnectionState>>(emptyMap())
    override val connectionStates: StateFlow<Map<String, McpConnectionState>> = _connectionStates.asStateFlow()

    override suspend fun listTools(server: McpServer): List<Tool> {
        toolsCache[server.id]?.let { return it }
        val client = clients.getOrPut(server.id) { McpClient(http, json, server, longTaskOf(server.id)) }
        val tools = client.listTools().map { McpTool(client, it) }
        toolsCache[server.id] = tools
        return tools
    }

    // 「长时任务运行」实时取值：每次调用现读 DataStore，保证会话期间拨开关即刻生效。
    private fun longTaskOf(serverId: String): suspend () -> Boolean =
        { serverId in settings.mcpLongTaskServerIds.first() }

    override fun cachedTools(): List<Tool> = toolsCache.values.flatten()

    override fun cachedToolCounts(): Map<String, Int> = toolsCache.mapValues { it.value.size }

    override suspend fun check(server: McpServer) {
        _connectionStates.update { it + (server.id to McpConnectionState.Checking) }
        // 空地址无法建连：直接判失败，避免 OkHttp 因空 URL 抛错（尤其 SSE 后台流）。
        if (server.url.isBlank()) {
            invalidate(server.id)
            _connectionStates.update { it + (server.id to McpConnectionState.Failed) }
            return
        }
        try {
            listTools(server)
            _connectionStates.update { it + (server.id to McpConnectionState.Connected) }
        } catch (e: Exception) {
            invalidate(server.id)
            _connectionStates.update { it + (server.id to McpConnectionState.Failed) }
        }
    }

    override fun invalidate(serverId: String) {
        clients.remove(serverId)?.close()
        toolsCache.remove(serverId)
        _connectionStates.update { it - serverId }
    }
}