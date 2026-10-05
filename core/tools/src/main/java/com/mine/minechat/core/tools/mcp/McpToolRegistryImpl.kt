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

/**
 * [McpToolRegistry] 实现：按 serverId 持有 client/session/工具缓存，
 * 对外提供发现（listTools）、探测（check）、同步读缓存（cachedTools）与连接状态流。
 */
class McpToolRegistryImpl(
    base: OkHttpClient,
    private val settings: ToolSettingsRepository,
) : McpToolRegistry {

    // 共享连接池（性能债务 #5）：从注入的共享客户端派生（core:tools 与 core:network 无编译期依赖，只能按
    // `OkHttpClient` 类型取），派生走 `base.newBuilder()` —— 与聊天/嵌入等站点共用同一连接池与线程池。
    // 建连/写沿用基座 30s/30s；MCP 的 streamable HTTP 是长挂连接，读超时保持 0（永不超时）。
    //
    // ⚠ 这个 0 只给 GET SSE 长连接用：健康的流可以合法地静默几分钟，给它设读超时会把好连接撕掉、
    // 让服务器看起来"掉线"。POST 那侧的单次上限由 McpClient 按调用打到 `Call.timeout()` 上，不走这里。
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

    /**
     * 「长时任务运行」的实时取值：每次调用现读一次 DataStore，而不是在 client 构造期快照或另存一份
     * StateFlow 缓存。理由——用户是在会话存活期间拨这个开关的，快照就得靠重连才生效；DataStore 的
     * `data` 本身是热的内存缓存，`first()` 不走磁盘，相对一次几秒的工具调用是噪声级开销。
     */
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