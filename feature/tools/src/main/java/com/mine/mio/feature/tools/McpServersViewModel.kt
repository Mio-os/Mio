package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.model.McpServer
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// MCP 服务器管理 VM：列表 + 增删改 + 启停 + 连接/协议诊断状态（试连 enabled server 供两态图标）。
class McpServersViewModel(
    private val mcpServerRepo: McpServerRepository,
    private val registry: McpToolRegistry,
    private val oauth: McpOAuthCoordinator = McpOAuthCoordinator.Noop,
) : ViewModel() {

    private val rawServers: StateFlow<List<McpServer>?> = mcpServerRepo.servers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val servers: StateFlow<List<McpServer>> = rawServers
        .map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val loaded: StateFlow<Boolean> = rawServers
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val connectionStates: StateFlow<Map<String, McpConnectionState>> = registry.connectionStates
    val serverStatuses: StateFlow<Map<String, McpServerStatus>> = registry.serverStatuses

    // 已连上服务器的工具数（同步读缓存）。
    fun toolCounts(): Map<String, Int> = registry.cachedToolCounts()

    // 试连所有启用 server（刷新两态图标），并行互不阻塞。
    fun refresh() {
        servers.value.filter { it.enabled }.forEach { server ->
            viewModelScope.launch { registry.check(server) }
        }
    }

    fun upsert(server: McpServer) {
        viewModelScope.launch {
            mcpServerRepo.upsert(server)
            registry.invalidate(server.id)
            if (server.enabled) registry.check(server)
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            mcpServerRepo.delete(id)
            registry.invalidate(id)
            oauth.clearToken(id)
        }
    }
}
