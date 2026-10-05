package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.McpServer
import kotlinx.coroutines.flow.StateFlow

/** MCP 服务器连接状态（运行时内存态，不落库）。 */
enum class McpConnectionState { Idle, Checking, Connected, Failed }

/**
 * MCP 工具注册表：连接 + 发现 MCP 服务器里的工具（initialize + tools/list），
 * 供 [ToolCatalog] 把 MCP 工具合并进聊天的 request 与 dispatch。
 * 接口在 domain，实现放 core:tools/mcp；feature:tools 仅依赖 domain 即可拿到它。
 */
interface McpToolRegistry {
    /** 各服务器当前连接状态（key = server id）；列表页据此画实心/描边图标。 */
    val connectionStates: StateFlow<Map<String, McpConnectionState>>

    /** 连接并拉取某服务器的完整工具清单（封装 initialize + tools/list；失败抛异常）。 */
    suspend fun listTools(server: McpServer): List<Tool>

    /** 所有已缓存的 MCP 工具（同步读；供 [ToolCatalog] 的非挂起 all()/findByName 读取）。 */
    fun cachedTools(): List<Tool>

    /** 按服务器分组的已缓存工具数（key = server id；仅试连成功过的有值，列表页说明行用）。 */
    fun cachedToolCounts(): Map<String, Int>

    /** 对某服务器做连接探测，结果写回 [connectionStates]（列表图标 / 刷新按钮用）。 */
    suspend fun check(server: McpServer)

    /** 失效某服务器的缓存与会话（服务器被删/禁用时调用）。 */
    fun invalidate(serverId: String)
}