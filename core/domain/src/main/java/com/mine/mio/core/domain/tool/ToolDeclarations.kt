package com.mine.mio.core.domain.tool

import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.resolveNativeWebSearch
import kotlinx.coroutines.flow.first

class ToolDeclarations(
    private val catalog: ToolCatalog,
    private val dispatcher: ToolDispatcher,
    private val descriptions: ToolDescriptionRepository,
    private val servers: McpServerRepository,
    private val reveals: ToolRevealRegistry,
) {
    suspend fun resolve(
        identity: TurnIdentity,
        groups: List<String>,
        model: ModelInfo,
        provider: Provider,
        enabled: Boolean = true,
        excludedGroups: Set<String> = emptySet(),
        config: com.mine.mio.core.model.SessionConfig? = identity.workspaceConfig ?: identity.runtimeConfig,
        selectedNames: Set<String>? = null,
    ): List<ToolDefinition> {
        if (!enabled || model.resolveNativeWebSearch(provider) == NativeWebSearch.GEMINI) return emptyList()
        val revealed = if (selectedNames == null) {
            reveals.revealed(identity.toolScopeId ?: identity.sessionId)
        } else {
            emptySet()
        }
        // 未勾选任何常驻组、无已揭示工具且未显式点名工具时直接返回空，避免无谓读取或探测 MCP。
        if (selectedNames == null && groups.isEmpty() && revealed.isEmpty()) return emptyList()
        // MCP 工具永不常驻：仅在已揭示隐藏工具或显式点名 selectedNames 时才解析并刷新 MCP 服务器池。
        val serverIds = if (selectedNames != null || revealed.isNotEmpty()) {
            servers.servers.first().filter { it.enabled }.map { it.id }
        } else {
            emptyList()
        }
        val overrides = descriptions.overrides.first()
        val pool = catalog.poolTools(serverIds)
        val selected = if (selectedNames == null)
            residentToolsWithRevealed(pool, groups, revealed)
        else pool.filter { it.definition.name in selectedNames }
        val available = selected.mapNotNull { tool ->
            val definition = tool.definitionFor(config)
            if (!modelVisibleTool(definition, identity, excludedGroups)) null
            else overrides[definition.name]?.let { definition.copy(description = it) } ?: definition
        }
        return dispatcher.filterOffers(identity, available)
    }
}
