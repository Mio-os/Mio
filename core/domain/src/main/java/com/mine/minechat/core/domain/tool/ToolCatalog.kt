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
 * **池子**（#67 工具按需暴露，取代旧 `bindingTools(勾选)`）：准入 = 全局——
 * [pooledLocalGroups]（null = 缺省全组入池）管本地组；[mcpServerIds] 传**已启用的** server id
 * （MCP 准入 = `server.enabled`，关掉时注册表已断连清缓存 ⇒ 天然 fail-closed）。
 * 池内工具可被 [SEARCH_TOOL_NAME] 搜到、可被执行；进不进上下文另由 [residentTools] 决定。
 */
suspend fun ToolCatalog.poolTools(
    pooledLocalGroups: Set<String>?,
    mcpServerIds: List<String>,
): List<Tool> {
    refreshMCP(mcpServerIds)
    return all()
        .filter {
            when (it.definition.source) {
                ToolSource.LOCAL -> pooledLocalGroups == null || it.definition.group in pooledLocalGroups
                ToolSource.MCP -> it.definition.group in mcpServerIds
            }
        }
        .distinctBy { it.definition.name }
}