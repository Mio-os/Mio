package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.NativeWebSearch
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.resolveNativeWebSearch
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
        config: com.mine.minechat.core.model.SessionConfig? = identity.workspaceConfig ?: identity.runtimeConfig,
        selectedNames: Set<String>? = null,
    ): List<ToolDefinition> {
        if (!enabled || model.resolveNativeWebSearch(provider) == NativeWebSearch.GEMINI) return emptyList()
        val serverIds = servers.servers.first().filter { it.enabled }.map { it.id }
        val overrides = descriptions.overrides.first()
        val pool = catalog.poolTools(serverIds)
        val selected = if (selectedNames == null)
            residentToolsWithRevealed(pool, groups, reveals.revealed(identity.toolScopeId ?: identity.sessionId))
        else pool.filter { it.definition.name in selectedNames }
        val available = selected.mapNotNull { tool ->
            val definition = tool.definitionFor(config)
            if (!modelVisibleTool(definition, identity, excludedGroups)) null
            else overrides[definition.name]?.let { definition.copy(description = it) } ?: definition
        }
        return dispatcher.filterOffers(identity, available)
    }
}
