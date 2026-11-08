package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog

// 工具目录实现：本地工具（静态）+ 插件工具（PluginManager 现取——装/卸/停即变）+ MCP 工具（经 McpToolRegistry 按需发现后并入）。
class ToolCatalogImpl(
    private val localTools: List<Tool>,
    private val registry: McpToolRegistry,
    private val mcpServerRepo: McpServerRepository,
    // 插件工具源（app 装配注入 PluginManager.pluginTools；缺省空 = 无插件面，测试/旧装配用）。
    private val pluginTools: () -> List<Tool> = { emptyList() },
) : ToolCatalog {

    override fun all(): List<Tool> = localTools + pluginTools() + registry.cachedTools()

    override fun findByName(name: String): Tool? =
        localTools.firstOrNull { it.definition.name == name }
            ?: pluginTools().firstOrNull { it.definition.name == name }
            ?: registry.cachedTools().firstOrNull { it.definition.name == name }

    override suspend fun refreshMCP(serverIds: List<String>) {
        for (id in serverIds.distinct()) {
            val server = mcpServerRepo.getById(id) ?: continue
            if (!server.enabled) continue
            registry.listTools(server) // 注册表按 serverId 缓存，重复调用即读缓存
        }
    }
}