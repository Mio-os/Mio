package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthResult
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.McpPromptInfo
import com.mine.mio.core.model.McpPromptResult
import com.mine.mio.core.model.McpReadSkillFileResult
import com.mine.mio.core.model.McpResourceInfo
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpSkillInfo
import com.mine.mio.core.model.McpTransport
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// MCP 服务器详情 VM（配置 + 工具两 tab）：load 回填配置并发现工具；支持协议诊断展示与 OAuth 2.1 授权闭环。
class McpServerDetailViewModel(
    private val mcpServerRepo: McpServerRepository,
    private val registry: McpToolRegistry,
    private val descriptionRepo: ToolDescriptionRepository,
    private val toolSettingsRepo: ToolSettingsRepository,
    private val oauth: McpOAuthCoordinator = McpOAuthCoordinator.Noop,
) : ViewModel() {

    private val _uiState = MutableStateFlow(McpServerDetailUiState())
    val uiState: StateFlow<McpServerDetailUiState> = _uiState.asStateFlow()

    private val _tools = MutableStateFlow<List<Tool>>(emptyList())
    val tools: StateFlow<List<Tool>> = _tools.asStateFlow()

    private val _connectionState = MutableStateFlow(McpConnectionState.Idle)
    val connectionState: StateFlow<McpConnectionState> = _connectionState.asStateFlow()

    private val _serverStatus = MutableStateFlow<McpServerStatus?>(null)
    val serverStatus: StateFlow<McpServerStatus?> = _serverStatus.asStateFlow()

    private val _overrides = MutableStateFlow<Map<String, String>>(emptyMap())
    val overrides: StateFlow<Map<String, String>> = _overrides.asStateFlow()

    private val _launchAuthUrl = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val launchAuthUrl: SharedFlow<String> = _launchAuthUrl.asSharedFlow()

    private val _prompts = MutableStateFlow<List<McpPromptInfo>>(emptyList())
    val prompts: StateFlow<List<McpPromptInfo>> = _prompts.asStateFlow()

    private val _resources = MutableStateFlow<List<McpResourceInfo>>(emptyList())
    val resources: StateFlow<List<McpResourceInfo>> = _resources.asStateFlow()

    private val _skills = MutableStateFlow<List<McpSkillInfo>>(emptyList())
    val skills: StateFlow<List<McpSkillInfo>> = _skills.asStateFlow()

    private val _extrasLoading = MutableStateFlow(false)
    val extrasLoading: StateFlow<Boolean> = _extrasLoading.asStateFlow()

    private val _extrasError = MutableStateFlow<String?>(null)
    val extrasError: StateFlow<String?> = _extrasError.asStateFlow()

    private var saveJob: Job? = null
    private var seeded = false
    private var nextHeaderId = 1L

    private fun allocateHeaderId(): Long = nextHeaderId++

    init {
        viewModelScope.launch {
            registry.serverStatuses.collect { map ->
                val id = _uiState.value.serverId
                if (id.isNotBlank()) _serverStatus.value = map[id]
            }
        }
        viewModelScope.launch {
            oauth.authorizedServerIds.collect { ids ->
                val id = _uiState.value.serverId
                if (id.isNotBlank()) _uiState.update { it.copy(oauthAuthorized = id in ids) }
            }
        }
        viewModelScope.launch {
            oauth.results.collect { res ->
                val id = _uiState.value.serverId
                if (id.isBlank() || res.serverId != id) return@collect
                when (res) {
                    is McpOAuthResult.Success -> {
                        _uiState.update { it.copy(oauthAuthorized = true, oauthBusy = false, oauthError = null) }
                        forceRefreshTools()
                    }
                    is McpOAuthResult.Failed -> {
                        _uiState.update { it.copy(oauthBusy = false, oauthError = res.message) }
                    }
                }
            }
        }
    }

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）。
    fun seed(server: McpServer) {
        if (seeded || _uiState.value.serverId.isNotBlank()) return
        seeded = true
        _uiState.value = McpServerDetailUiState(
            serverId = server.id,
            name = server.name,
            transport = server.transport,
            url = server.url,
            headersJson = server.headersJson,
            headers = McpHeaderCodec.parse(server.headersJson, ::allocateHeaderId),
            enabled = server.enabled,
            oauthAuthorized = server.id in oauth.authorizedServerIds.value,
        )
        _serverStatus.value = registry.serverStatuses.value[server.id]
    }

    fun load(serverId: String) {
        viewModelScope.launch {
            val server = runCatching { mcpServerRepo.getById(serverId) }.getOrNull() ?: return@launch
            val longTaskIds = runCatching {
                kotlinx.coroutines.withTimeoutOrNull(5_000L) { toolSettingsRepo.mcpLongTaskServerIds.first() }
            }.getOrNull().orEmpty()
            _uiState.value = McpServerDetailUiState(
                serverId = server.id,
                name = server.name,
                transport = server.transport,
                url = server.url,
                headersJson = server.headersJson,
                headers = McpHeaderCodec.parse(server.headersJson, ::allocateHeaderId),
                enabled = server.enabled,
                longTask = server.id in longTaskIds,
                oauthAuthorized = server.id in oauth.authorizedServerIds.value,
            )
            _serverStatus.value = registry.serverStatuses.value[server.id]
            _overrides.value = runCatching {
                kotlinx.coroutines.withTimeoutOrNull(5_000L) { descriptionRepo.overrides.first() }
            }.getOrNull().orEmpty()
            if (server.enabled) refreshTools()
        }
    }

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
                    _serverStatus.value = registry.serverStatuses.value[id]
                }
                .onFailure { err ->
                    _tools.value = emptyList()
                    _connectionState.value = McpConnectionState.Failed
                    _serverStatus.value = registry.serverStatuses.value[id]
                        ?: McpServerStatus(errorMessage = err.message)
                }
        }
    }

    // 主动强制刷新：清缓存与旧会话后立即重连探测。
    fun forceRefreshTools() {
        val id = _uiState.value.serverId
        if (id.isBlank()) return
        registry.invalidate(id)
        refreshTools()
    }

    fun refreshExtras() {
        val id = _uiState.value.serverId
        if (id.isBlank()) return
        viewModelScope.launch {
            val server = mcpServerRepo.getById(id) ?: return@launch
            if (!server.enabled) {
                _prompts.value = emptyList()
                _resources.value = emptyList()
                _skills.value = emptyList()
                return@launch
            }
            _extrasLoading.value = true
            _extrasError.value = null
            val errors = mutableListOf<String>()
            runCatching { registry.listPrompts(server) }
                .onSuccess { _prompts.value = it }
                .onFailure { _prompts.value = emptyList(); it.message?.let { m -> errors += "提示模板：$m" } }
            runCatching { registry.listResources(server) }
                .onSuccess { _resources.value = it }
                .onFailure { _resources.value = emptyList(); it.message?.let { m -> errors += "资源：$m" } }
            runCatching { registry.listSkills(server) }
                .onSuccess { _skills.value = it.skills }
                .onFailure { _skills.value = emptyList(); it.message?.let { m -> errors += "技能：$m" } }
            _extrasError.value = errors.takeIf { it.isNotEmpty() }?.joinToString("；")
            _extrasLoading.value = false
        }
    }

    suspend fun renderPrompt(name: String, args: Map<String, String>): Result<McpPromptResult> {
        val id = _uiState.value.serverId
        val server = mcpServerRepo.getById(id) ?: return Result.failure(IllegalStateException("MCP 服务不存在"))
        return runCatching { registry.getPrompt(server, name, args) }
    }

    suspend fun readResourcePreview(uri: String): Result<String> {
        val id = _uiState.value.serverId
        val server = mcpServerRepo.getById(id) ?: return Result.failure(IllegalStateException("MCP 服务不存在"))
        return runCatching { registry.readResource(server, uri).html }
    }

    suspend fun readSkillFileVerified(uri: String, expectedSha256: String?): Result<McpReadSkillFileResult> {
        val id = _uiState.value.serverId
        val server = mcpServerRepo.getById(id) ?: return Result.failure(IllegalStateException("MCP 服务不存在"))
        return runCatching { registry.readSkillFile(server, uri, expectedSha256) }
    }

    fun onNameChange(value: String) = _uiState.update { it.copy(name = value) }
    fun onTransportChange(transport: McpTransport) = _uiState.update { it.copy(transport = transport) }
    fun onUrlChange(value: String) = _uiState.update { it.copy(url = value.singleLine()) }

    fun onAddHeader() = _uiState.update {
        it.copy(headers = it.headers + McpHeaderEntry(id = allocateHeaderId()))
    }

    fun onHeaderKeyChange(id: Long, key: String) = updateHeaders { list ->
        list.map { if (it.id == id) it.copy(key = key.singleLine()) else it }
    }

    fun onHeaderValueChange(id: Long, value: String) = updateHeaders { list ->
        list.map { if (it.id == id) it.copy(value = value.singleLine()) else it }
    }

    fun onRemoveHeader(id: Long) = updateHeaders { list -> list.filterNot { it.id == id } }

    private fun updateHeaders(transform: (List<McpHeaderEntry>) -> List<McpHeaderEntry>) {
        _uiState.update { current ->
            val updated = transform(current.headers)
            current.copy(headers = updated, headersJson = McpHeaderCodec.encode(updated))
        }
    }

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
                _serverStatus.value = null
            }
        }
    }

    fun onLongTaskChange(enabled: Boolean) {
        val id = _uiState.value.serverId
        _uiState.update { it.copy(longTask = enabled) }
        if (id.isBlank()) return
        viewModelScope.launch { toolSettingsRepo.setMcpLongTask(id, enabled) }
    }

    fun onAuthorizeClick() {
        val s = _uiState.value
        if (s.serverId.isBlank() || s.url.isBlank() || s.oauthBusy) return
        _uiState.update { it.copy(oauthBusy = true) }
        viewModelScope.launch {
            val server = McpServer(
                id = s.serverId,
                name = s.name,
                transport = s.transport,
                url = s.url.trim(),
                headersJson = s.headersJson,
                enabled = s.enabled,
            )
            runCatching { oauth.startAuthorization(server, _serverStatus.value?.authChallenge) }
                .onSuccess { authUrl ->
                    _uiState.update { it.copy(oauthBusy = false, oauthError = null) }
                    _launchAuthUrl.tryEmit(authUrl)
                }
                .onFailure { e ->
                    _uiState.update { it.copy(oauthBusy = false, oauthError = e.message ?: "发起 OAuth 失败") }
                }
        }
    }

    fun onClearAuthClick() {
        val id = _uiState.value.serverId
        if (id.isBlank()) return
        viewModelScope.launch {
            oauth.clearToken(id)
            _uiState.update { it.copy(oauthAuthorized = false, oauthError = null) }
            registry.invalidate(id)
            if (_uiState.value.enabled) refreshTools()
        }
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
                _serverStatus.value = null
            }
        }
        return true
    }

    fun onDelete() {
        val id = _uiState.value.serverId
        viewModelScope.launch {
            mcpServerRepo.delete(id)
            registry.invalidate(id)
            if (id.isNotBlank()) {
                toolSettingsRepo.setMcpLongTask(id, false)
                oauth.clearToken(id)
            }
        }
    }

    fun onDescriptionChange(toolName: String, text: String) {
        _overrides.update { it + (toolName to text) }
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(300)
            descriptionRepo.setOverride(toolName, text)
        }
    }
}

private fun String.singleLine(): String = filterNot { it == '\n' || it == '\r' }
