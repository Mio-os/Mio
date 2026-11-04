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
 * **池子**（#67 工具按需暴露，取代旧 `bindingTools(勾选)`）：本地工具 100% 入池（无入池开关——
 * 随时可调，常驻与否另由 [residentTools] 按助手/会话勾选组解析）；MCP 准入 = [mcpServerIds] 传
 * **已启用的** server id（`server.enabled` = 入池开关，关掉时注册表已断连清缓存 ⇒ 天然 fail-closed）。
 * 池内工具可被 [SEARCH_TOOL_NAME] 搜到、可被执行；MCP 工具不常驻，靠搜索揭示。
 */
suspend fun ToolCatalog.poolTools(mcpServerIds: List<String>): List<Tool> {
    refreshMCP(mcpServerIds)
    return all()
        .filter {
            it.definition.source == ToolSource.LOCAL ||
                (it.definition.source == ToolSource.MCP && it.definition.group in mcpServerIds)
        }
        .distinctBy { it.definition.name }
}