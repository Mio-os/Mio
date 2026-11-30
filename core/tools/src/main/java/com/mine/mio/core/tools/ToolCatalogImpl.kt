package com.mine.mio.core.tools

import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.tool.DynamicToolRegistry
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

// 工具目录实现：本地工具（静态）+ 动态注册工具（HarnessContext 热插拔）+ 插件工具 + MCP 工具（按需发现）。
class ToolCatalogImpl(
    private val localTools: List<Tool>,
    private val registry: McpToolRegistry,
    private val mcpServerRepo: McpServerRepository,
    // 插件工具源（app 装配注入 PluginManager.pluginTools；缺省空 = 无插件面，测试/旧装配用）。
    private val pluginTools: () -> List<Tool> = { emptyList() },
    private val configuredTools: suspend () -> List<Tool> = { emptyList() },
    private val dynamicTools: DynamicToolRegistry? = null,
) : ToolCatalog {

    private fun registeredDynamic(): List<Tool> = dynamicTools?.all().orEmpty()

    override fun all(): List<Tool> = localTools + registeredDynamic() + pluginTools() + registry.cachedTools()

    override fun findByName(name: String): Tool? =
        localTools.firstOrNull { it.definition.name == name }
            ?: dynamicTools?.findByName(name)
            ?: pluginTools().firstOrNull { it.definition.name == name }
            ?: registry.cachedTools().firstOrNull { it.definition.name == name }

    override suspend fun currentTools(): List<Tool> {
        val configured = configuredTools()
        val dynamic = registeredDynamic()
        if (configured.isEmpty()) return all()
        val reserved = configured.mapTo(hashSetOf()) { it.definition.name }
        val external = dynamic + pluginTools() + registry.cachedTools()
        return localTools + configured + external.filterNot { it.definition.name in reserved }
    }

    override suspend fun resolveTool(name: String): Tool? =
        localTools.firstOrNull { it.definition.name == name }
            ?: configuredTools().firstOrNull { it.definition.name == name }
            ?: dynamicTools?.findByName(name)
            ?: pluginTools().firstOrNull { it.definition.name == name }
            ?: registry.cachedTools().firstOrNull { it.definition.name == name &&
                mcpServerRepo.getById(it.definition.group)?.enabled == true }

    override suspend fun refreshMCP(serverIds: List<String>) {
        for (id in serverIds.distinct()) {
            val server = mcpServerRepo.getById(id) ?: continue
            if (!server.enabled) continue
            try {
                registry.listTools(server) // 注册表按 serverId 缓存，重复调用即读缓存
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 单台 MCP 鉴权失效/断网/超时仅隔离跳过（诊断状态已写入 registry.serverStatuses），绝不阻断正常对话或其他工具。
                MineLog.w("McpCatalog", "跳过 MCP 服务器「${server.name}」(${server.id}) 刷新：${e.message}")
            }
        }
    }
}
