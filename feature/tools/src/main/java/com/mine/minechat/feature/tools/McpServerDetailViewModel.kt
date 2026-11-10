package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// MCP 服务器详情 VM（配置 + 工具两 tab）：load 回填配置并发现工具；保存写连配置；工具描述复用覆盖表。
class McpServerDetailViewModel(
    private val mcpServerRepo: McpServerRepository,
    private val registry: McpToolRegistry,
    private val descriptionRepo: ToolDescriptionRepository,
    private val toolSettingsRepo: ToolSettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(McpServerDetailUiState())
    val uiState: StateFlow<McpServerDetailUiState> = _uiState.asStateFlow()

    private val _tools = MutableStateFlow<List<Tool>>(emptyList())
    val tools: StateFlow<List<Tool>> = _tools.asStateFlow()

    private val _connectionState = MutableStateFlow(McpConnectionState.Idle)
    val connectionState: StateFlow<McpConnectionState> = _connectionState.asStateFlow()

    private val _overrides = MutableStateFlow<Map<String, String>>(emptyMap())
    val overrides: StateFlow<Map<String, String>> = _overrides.asStateFlow()

    private var saveJob: Job? = null

    private var seeded = false

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // longTask 标记与工具清单由 load() 到场补真值（seed 期先 false）。
    fun seed(server: McpServer) {
        if (seeded || _uiState.value.serverId.isNotBlank()) return
        seeded = true
        _uiState.value = McpServerDetailUiState(
            serverId = server.id,
            name = server.name,
            transport = server.transport,
            url = server.url,
            headersJson = server.headersJson,
            enabled = server.enabled,
        )
    }

    fun load(serverId: String) {
        viewModelScope.launch {
            val server = mcpServerRepo.getById(serverId) ?: return@launch
            _uiState.value = McpServerDetailUiState(
                serverId = server.id,
                name = server.name,
                transport = server.transport,
                url = server.url,
                headersJson = server.headersJson,
                enabled = server.enabled,
                longTask = server.id in toolSettingsRepo.mcpLongTaskServerIds.first(),
            )
            _overrides.value = descriptionRepo.overrides.first()
            if (server.enabled) refreshTools()
        }
    }

    // 发现（或读缓存）该服务器工具，并报告连接状态（工具 tab 用）。
    fun refreshTools() {
        val id = _uiState.value.serverId
        if (id.isBlank()) return
        viewModelScope.launch {
            val server = mcpServerRepo.getById(id) ?: return@launch
            if (!server.enabled) {
                _tools.value = emptyList()
                _connectionState.value = McpConnectionState.Idle
                return@launch
            }
            _connectionState.value = McpConnectionState.Checking
            runCatching { registry.listTools(server) }
                .onSuccess {
                    _tools.value = it
                    _connectionState.value = McpConnectionState.Connected
                }
                .onFailure {
                    _tools.value = emptyList()
                    _connectionState.value = McpConnectionState.Failed
                }
        }
    }

    fun onNameChange(value: String) = _uiState.update { it.copy(name = value) }
    fun onTransportChange(transport: McpTransport) = _uiState.update { it.copy(transport = transport) }
    fun onUrlChange(value: String) = _uiState.update { it.copy(url = value.singleLine()) }
    fun onHeadersChange(value: String) = _uiState.update { it.copy(headersJson = value) }

    // 启用开关：拨动即落库即生效（取库内已存形态，草稿不掺入）；启用后立即重连探测，禁用即清空工具与状态。
    fun onEnabledChange(enabled: Boolean) {
        val id = _uiState.value.serverId
        _uiState.update { it.copy(enabled = enabled) }
        if (id.isBlank()) return
        viewModelScope.launch {
            val server = mcpServerRepo.getById(id) ?: return@launch
            mcpServerRepo.upsert(server.copy(enabled = enabled))
            registry.invalidate(id)
            if (enabled) {
                refreshTools()
            } else {
                _tools.value = emptyList()
                _connectionState.value = McpConnectionState.Idle
            }
        }
    }

    // 「长时任务运行」：拨动即落盘即生效，不随「保存」提交（本机运行偏好，免重连生效）。
    fun onLongTaskChange(enabled: Boolean) {
        val id = _uiState.value.serverId
        _uiState.update { it.copy(longTask = enabled) }
        if (id.isBlank()) return
        viewModelScope.launch { toolSettingsRepo.setMcpLongTask(id, enabled) }
    }

    // 保存配置；名称为空视为失败（不落库）。
    fun onSave(): Boolean {
        val s = _uiState.value
        if (s.name.isBlank()) return false
        viewModelScope.launch {
            val server = McpServer(
                id = s.serverId,
                name = s.name,
                transport = s.transport,
                url = s.url,
                headersJson = s.headersJson,
                enabled = s.enabled,
            )
            mcpServerRepo.upsert(server)
            registry.invalidate(s.serverId)
            if (s.enabled) {
                refreshTools()
            } else {
                _tools.value = emptyList()
                _connectionState.value = McpConnectionState.Idle
            }
        }
        return true
    }

    fun onDelete() {
        val id = _uiState.value.serverId
        viewModelScope.launch {
            mcpServerRepo.delete(id)
            registry.invalidate(id)
            // 顺带清掉「长时任务运行」残留，防 id 复用带走旧开关
            if (id.isNotBlank()) toolSettingsRepo.setMcpLongTask(id, false)
        }
    }

    // 编辑工具「给模型的描述」：先即时回显，再防抖落盘。
    fun onDescriptionChange(toolName: String, text: String) {
        _overrides.update { it + (toolName to text) }
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(300)
            descriptionRepo.setOverride(toolName, text)
        }
    }
}

// 单行输入去换行（地址字段粘贴带换行时只拿掉换行符，保留空格）。
private fun String.singleLine(): String = filterNot { it == '\n' || it == '\r' }