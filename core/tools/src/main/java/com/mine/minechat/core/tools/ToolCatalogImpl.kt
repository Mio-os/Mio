package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog

/**
 * 工具目录实现：本地工具（静态）+ MCP 工具（经 [McpToolRegistry] 按需发现后并入）。
 * 聊天侧先 [ToolCatalog.refreshMCP] 发现目标 server，再 [ToolCatalog.all]/[ToolCatalog.findByName] 读注册表缓存。
 */
class ToolCatalogImpl(
    private val localTools: List<Tool>,
    private val registry: McpToolRegistry,
    private val mcpServerRepo: McpServerRepository,
) : ToolCatalog {

    override fun all(): List<Tool> = localTools + registry.cachedTools()

    override fun findByName(name: String): Tool? =
        localTools.firstOrNull { it.definition.name == name }
            ?: registry.cachedTools().firstOrNull { it.definition.name == name }

    override suspend fun refreshMCP(serverIds: List<String>) {
        for (id in serverIds.distinct()) {
            val server = mcpServerRepo.getById(id) ?: continue
            if (!server.enabled) continue
            registry.listTools(server) // 注册表按 serverId 缓存，重复调用即读缓存
        }
    }
}