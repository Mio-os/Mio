package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.McpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// MCP 服务器连接状态（运行时内存态，不落库）。
enum class McpConnectionState { Idle, Checking, Connected, Failed }

// MCP 实际协商出的协议形态（供配置页与列表副标题展示诊断）。
enum class McpProtocolMode { STATELESS_HTTP, STREAMABLE_HTTP, LEGACY_SSE }

// MCP 运行时诊断快照（不落库）：记录协商版本、传输形态、服务端能力与失败/鉴权提示。
data class McpServerStatus(
    val protocolVersion: String? = null,
    val mode: McpProtocolMode? = null,
    val serverName: String? = null,
    val supportsTasks: Boolean = false,
    val authRequired: Boolean = false,
    val authChallenge: String? = null,
    val errorMessage: String? = null,
)

private val EmptyMcpStatuses: StateFlow<Map<String, McpServerStatus>> = MutableStateFlow(emptyMap())

// MCP 工具注册表：连接并发现 MCP 服务器的工具，供 ToolCatalog 合并进聊天的 request 与 dispatch。
// 接口在 domain，实现放 core:tools/mcp。
interface McpToolRegistry {
    // 各服务器当前连接状态（key = server id）。
    val connectionStates: StateFlow<Map<String, McpConnectionState>>

    // 各服务器运行时协议与错误诊断（key = server id）。
    val serverStatuses: StateFlow<Map<String, McpServerStatus>>
        get() = EmptyMcpStatuses

    // 连接并拉取某服务器的完整工具清单；失败抛异常。
    suspend fun listTools(server: McpServer): List<Tool>

    // 所有已缓存的 MCP 工具（同步读，供 ToolCatalog 非挂起读取）。
    fun cachedTools(): List<Tool>

    // 按服务器分组的已缓存工具数（key = server id）。
    fun cachedToolCounts(): Map<String, Int>

    // 对某服务器做连接探测，结果写回 connectionStates 与 serverStatuses。
    suspend fun check(server: McpServer)

    // 失效某服务器的缓存与会话（服务器被删/禁用/改配置时调用）。
    fun invalidate(serverId: String)
}
