package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.domain.prompt.memory.StorySceneMemory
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
    ): List<ToolDefinition> {
        if (!enabled || model.resolveNativeWebSearch(provider) == NativeWebSearch.GEMINI) return emptyList()
        val serverIds = servers.servers.first().filter { it.enabled }.map { it.id }
        val overrides = descriptions.overrides.first()
        val available = residentToolsWithRevealed(
            catalog.poolTools(serverIds), groups, reveals.revealed(identity.toolScopeId ?: identity.sessionId),
        ).mapNotNull { tool ->
            val definition = tool.definition
            if (definition.group in excludedGroups || definition.name == StorySceneMemory.TOOL) null
            else overrides[definition.name]?.let { definition.copy(description = it) } ?: definition
        }
        return dispatcher.filterOffers(identity, available)
    }
}
