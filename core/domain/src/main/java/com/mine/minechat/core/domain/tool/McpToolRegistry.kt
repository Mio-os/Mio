package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.McpServer
import kotlinx.coroutines.flow.StateFlow

// MCP 服务器连接状态（运行时内存态，不落库）。
enum class McpConnectionState { Idle, Checking, Connected, Failed }

// MCP 工具注册表：连接并发现 MCP 服务器的工具，供 ToolCatalog 合并进聊天的 request 与 dispatch。
// 接口在 domain，实现放 core:tools/mcp。
interface McpToolRegistry {
    // 各服务器当前连接状态（key = server id）。
    val connectionStates: StateFlow<Map<String, McpConnectionState>>

    // 连接并拉取某服务器的完整工具清单；失败抛异常。
    suspend fun listTools(server: McpServer): List<Tool>

    // 所有已缓存的 MCP 工具（同步读，供 ToolCatalog 非挂起读取）。
    fun cachedTools(): List<Tool>

    // 按服务器分组的已缓存工具数（key = server id）。
    fun cachedToolCounts(): Map<String, Int>

    // 对某服务器做连接探测，结果写回 connectionStates。
    suspend fun check(server: McpServer)

    // 失效某服务器的缓存与会话（服务器被删/禁用时调用）。
    fun invalidate(serverId: String)
}