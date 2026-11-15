package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ToolSource

// 工具目录：聚合当前可用的工具（本地全集 + 已发现的 MCP 工具）。
interface ToolCatalog {
    // 全部已注册工具（本地 + 已发现的 MCP）。
    fun all(): List<Tool>

    // 按名字查（null = 未注册）。
    fun findByName(name: String): Tool?

    suspend fun currentTools(): List<Tool> = all()
    suspend fun resolveTool(name: String): Tool? = findByName(name)

    // 按需发现指定 serverId 的 MCP 工具（幂等；server 不存在或未启用则跳过）。
    suspend fun refreshMCP(serverIds: List<String>)
}

// 工具池：本地与插件工具 100% 入池；MCP 准入 = mcpServerIds 传已启用的 server id（enabled 即入池开关，fail-closed）。
// 池内工具可被搜索揭示并执行；MCP 工具不常驻。per-tool 禁用集（D7）已于 2026-11-10 退役——存在即可搜可调。
suspend fun ToolCatalog.poolTools(
    mcpServerIds: List<String>,
): List<Tool> {
    refreshMCP(mcpServerIds)
    return currentTools().filter { !it.definition.isExcluded() && it.isAvailable() }
        .filter {
            it.definition.source == ToolSource.LOCAL ||
                it.definition.source == ToolSource.PLUGIN ||
                (it.definition.source == ToolSource.MCP && it.definition.group in mcpServerIds)
        }
        .distinctBy { it.definition.name }
}