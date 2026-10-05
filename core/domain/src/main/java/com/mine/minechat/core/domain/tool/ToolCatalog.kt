package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolSource

/** 工具目录：聚合「当前可用的工具」（本地全集 + 已发现的 MCP 工具）。 */
interface ToolCatalog {
    /** 全部已注册工具（本地 + 已发现的 MCP）。 */
    fun all(): List<Tool>

    /** 按名字查（null = 未注册）。 */
    fun findByName(name: String): Tool?

    /** 按需发现指定 serverId 的 MCP 工具（幂等；server 不存在或未启用则跳过）。 */
    suspend fun refreshMCP(serverIds: List<String>)
}

/**
 * 把组 id 列表解析成要进请求体的工具清单：
 * [localGroups] 匹配本地工具（group = "moegirl" 等）；[mcpServerIds] 匹配 MCP 工具（group = server id）。
 * 先 [ToolCatalog.refreshMCP] 确保目标 MCP 已发现，再按组过滤。
 */
suspend fun ToolCatalog.bindingTools(localGroups: List<String>, mcpServerIds: List<String>): List<Tool> {
    refreshMCP(mcpServerIds)
    return all()
        .filter {
            it.definition.group in localGroups ||
                (it.definition.source == ToolSource.MCP && it.definition.group in mcpServerIds)
        }
        .distinctBy { it.definition.name }
}