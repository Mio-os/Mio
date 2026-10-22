package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 会话·MCP 工具页 VM（#54）：server 级勾选读写**当前会话 config 快照**（`enabledMcpTools`），
 * 分流写——已建会话 = `updateConfig`；新聊天态 = 直写助手出厂值。与 [SessionLocalToolsViewModel] 成对。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionMcpToolsViewModel(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    mcpServerRepo: McpServerRepository,
    private val registry: McpToolRegistry,
) : ViewModel() {

    private val sessionConfig: StateFlow<SessionConfig?> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null)
            else sessionRepo.observeById(sid).map { it?.config }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val currentAssistant: StateFlow<Assistant?> = combine(
        selection.currentAssistantId,
        assistantRepo.assistants,
    ) { id, list -> list.firstOrNull { it.id == id } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 数据面：会话快照优先，新聊天/哨兵回退助手当前值。 */
    val config: StateFlow<SessionConfig?> = combine(sessionConfig, currentAssistant) { config, assistant ->
        assistant?.let { PromptRouteResolver.effectiveConfig(config, it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val servers: StateFlow<List<McpServer>> = mcpServerRepo.servers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val connectionStates: StateFlow<Map<String, McpConnectionState>> = registry.connectionStates

    /** 已连上服务器的工具数（同步读缓存，机制同 [McpServersViewModel.toolCounts]）。 */
    fun toolCounts(): Map<String, Int> = registry.cachedToolCounts()

    /** 试连所有启用 server（刷新两态图标 + 工具数缓存）：并行、互不阻塞。 */
    fun refresh() {
        servers.value.filter { it.enabled }.forEach { server ->
            viewModelScope.launch { registry.check(server) }
        }
    }

    fun onToggleServer(serverId: String, enabled: Boolean) {
        val sid = selection.selectedSessionId.value
        if (sid.isNullOrBlank()) {
            viewModelScope.launch {
                val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
                val newList = if (enabled) a.enabledMcpTools + serverId else a.enabledMcpTools - serverId
                assistantRepo.upsert(a.copy(enabledMcpTools = newList.distinct()))
            }
        } else {
            viewModelScope.launch {
                sessionRepo.updateConfig(sid) { c ->
                    val base = c ?: SessionConfig()
                    val newList = if (enabled) base.enabledMcpTools + serverId else base.enabledMcpTools - serverId
                    base.copy(enabledMcpTools = newList.distinct())
                }
            }
        }
    }
}
