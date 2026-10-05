package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.model.McpServer
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** MCP 服务器管理：列表 + 增删改 + 启停（server 级）+ 连接状态（试连 enabled server 供两态图标）。 */
class McpServersViewModel(
    private val mcpServerRepo: McpServerRepository,
    private val registry: McpToolRegistry,
) : ViewModel() {

    val servers: StateFlow<List<McpServer>> = mcpServerRepo.servers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val connectionStates: StateFlow<Map<String, McpConnectionState>> = registry.connectionStates

    /** 已连上服务器的工具数（同步读缓存；check 先填缓存后写 Connected，connectionStates 驱动的重组里读到的即新值）。 */
    fun toolCounts(): Map<String, Int> = registry.cachedToolCounts()

    /** 试连所有启用 server（刷新两态图标）：并行、互不阻塞，各自写回自己的状态。 */
    fun refresh() {
        servers.value.filter { it.enabled }.forEach { server ->
            viewModelScope.launch { registry.check(server) }
        }
    }

    fun upsert(server: McpServer) {
        viewModelScope.launch {
            mcpServerRepo.upsert(server)
            registry.invalidate(server.id)
            if (server.enabled) registry.check(server) // 保存后按新配置重连
        }
    }

    fun toggleServer(id: String, enabled: Boolean) {
        val target = servers.value.firstOrNull { it.id == id } ?: return
        upsert(target.copy(enabled = enabled))
    }

    fun delete(id: String) {
        viewModelScope.launch {
            mcpServerRepo.delete(id)
            registry.invalidate(id)
        }
    }
}