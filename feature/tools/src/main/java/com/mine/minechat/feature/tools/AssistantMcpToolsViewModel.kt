package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 助手·MCP 服务器勾选：server 级勾选写入 [Assistant.enabledMcpTools]（勾选 = 该 server 全部工具可用）。 */
class AssistantMcpToolsViewModel(
    private val assistantRepo: AssistantRepository,
    mcpServerRepo: McpServerRepository,
    private val registry: McpToolRegistry,
) : ViewModel() {

    private val _assistant = MutableStateFlow<Assistant?>(null)

    /** 助手行本体（出厂值；组件只吃 [config] 投影，单测/宿主需要原行时读这里）。 */
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    /** 数据面 = 出厂合成（#54：组件吃 [SessionConfig]，本页喂 `of(assistant)`；写回仍是助手行）。 */
    val config: StateFlow<SessionConfig?> = _assistant
        .map { it?.let(SessionConfig::of) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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

    fun load(assistantId: String) {
        viewModelScope.launch { _assistant.value = assistantRepo.getById(assistantId) }
    }

    fun onToggleServer(serverId: String, enabled: Boolean) {
        val current = _assistant.value ?: return
        val newList = if (enabled) current.enabledMcpTools + serverId else current.enabledMcpTools - serverId
        val updated = current.copy(enabledMcpTools = newList.distinct())
        _assistant.value = updated
        viewModelScope.launch { assistantRepo.upsert(updated) }
    }
}