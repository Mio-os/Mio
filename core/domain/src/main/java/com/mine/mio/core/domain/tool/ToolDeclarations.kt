package com.mine.mio.core.domain.tool

import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.allowsToolsWithNativeWebSearch
import kotlinx.coroutines.flow.first

data class ResolvedToolOffers(
    val definitions: List<ToolDefinition>,
    val comfyOffers: Map<String, com.mine.mio.core.comfy.ComfyOffer> = emptyMap(),
)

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
    ): List<ToolDefinition> = resolveWithOffers(
        identity = identity,
        groups = groups,
        model = model,
        provider = provider,
        enabled = enabled,
        excludedGroups = excludedGroups,
        config = config,
        selectedNames = selectedNames,
    ).definitions

    suspend fun resolveWithOffers(
        identity: TurnIdentity,
        groups: List<String>,
        model: ModelInfo,
        provider: Provider,
        enabled: Boolean = true,
        excludedGroups: Set<String> = emptySet(),
        config: com.mine.mio.core.model.SessionConfig? = identity.workspaceConfig ?: identity.runtimeConfig,
        selectedNames: Set<String>? = null,
    ): ResolvedToolOffers {
        if (!enabled || !model.allowsToolsWithNativeWebSearch(provider)) return ResolvedToolOffers(emptyList())
        val revealed = if (selectedNames == null) {
            reveals.revealed(identity.toolScopeId ?: identity.sessionId)
        } else {
            emptySet()
        }
        // 未勾选任何常驻组、无已揭示工具且未显式点名工具时直接返回空，避免无谓读取或探测 MCP。
        if (selectedNames == null && groups.isEmpty() && revealed.isEmpty()) return ResolvedToolOffers(emptyList())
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
        val offersByName = linkedMapOf<String, com.mine.mio.core.comfy.ComfyOffer>()
        val available = selected.mapNotNull { tool ->
            if (!tool.isAvailableFor(identity)) return@mapNotNull null
            val definition = tool.definitionFor(config)
            val allowed = identity.allowedToolNames
            if (!modelVisibleTool(definition, identity, excludedGroups)) null
            else if (allowed != null && definition.name !in allowed) null
            else {
                if (tool is ComfyOfferTool) {
                    tool.resolveComfyOffer(config)?.let { offersByName[definition.name] = it }
                }
                overrides[definition.name]?.let { definition.copy(description = it) } ?: definition
            }
        }
        val filtered = dispatcher.filterOffers(identity, available)
        val keptNames = filtered.mapTo(hashSetOf()) { it.name }
        return ResolvedToolOffers(
            definitions = filtered,
            comfyOffers = offersByName.filterKeys { it in keptNames },
        )
    }
}
