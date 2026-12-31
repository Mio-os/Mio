package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.remote.ServerNodesController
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
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.validateHttpUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// MCP 服务器详情 VM（配置 + 工具 + 扩展三 tab）：load 回填配置并发现工具；全异步路径受控收容异常并经 events 回执。
class McpServerDetailViewModel(
    private val mcpServerRepo: McpServerRepository,
    private val registry: McpToolRegistry,
    private val descriptionRepo: ToolDescriptionRepository,
    private val toolSettingsRepo: ToolSettingsRepository,
    private val oauth: McpOAuthCoordinator = McpOAuthCoordinator.Noop,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val boundNodeId: String? = serverNodes?.activeState?.value?.activeNodeId
    private fun isBoundNodeActive(): Boolean =
        boundNodeId == null || serverNodes?.activeState?.value?.activeNodeId == boundNodeId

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
    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()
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

    private var loadJob: Job? = null
    private var refreshToolsJob: Job? = null
    private var refreshExtrasJob: Job? = null
    private val saveJobs = mutableMapOf<String, Job>()
    private val pendingDescriptions = mutableMapOf<String, String>()
    private var seeded = false
    private var nextHeaderId = 1L

    private fun allocateHeaderId(): Long = nextHeaderId++
    private fun notify(text: String, type: AppSnackbarType) {
        if (isBoundNodeActive()) _events.tryEmit(AppSnackbarNotice(text, type))
    }
    private inline fun <T> guarded(op: String, onError: (Exception) -> T, block: () -> T): T =
        guardedMcpCall(TAG, op, onError, block)
    private inline fun runBestEffort(op: String, block: () -> Unit) { guarded(op, { Unit }, block) }

    init {
        viewModelScope.launch {
            registry.serverStatuses
                .catch { e -> MineLog.w(TAG, "observe serverStatuses failed", e) }
                .collect { map ->
                    if (!isBoundNodeActive()) return@collect
                    _uiState.value.serverId.takeIf(String::isNotBlank)?.let { _serverStatus.value = map[it] }
                }
        }
        viewModelScope.launch {
            oauth.authorizedServerIds
                .catch { e -> MineLog.w(TAG, "observe authorizedServerIds failed", e) }
                .collect { ids ->
                    if (!isBoundNodeActive()) return@collect
                    _uiState.value.serverId.takeIf(String::isNotBlank)?.let { id ->
                        _uiState.update { it.copy(oauthAuthorized = id in ids) }
                    }
                }
        }
        viewModelScope.launch {
            oauth.results
                .catch { e -> MineLog.w(TAG, "observe oauth results failed", e) }
                .collect { res ->
                    if (!isBoundNodeActive()) return@collect
                    val id = _uiState.value.serverId
                    if (id.isBlank() || res.serverId != id) return@collect
                    when (res) {
                        is McpOAuthResult.Success -> {
                            _uiState.update { it.copy(oauthAuthorized = true, oauthBusy = false, oauthError = null) }
                            forceRefreshTools()
                        }
                        is McpOAuthResult.Failed -> _uiState.update { it.copy(oauthBusy = false, oauthError = res.message) }
                    }
                }
        }
    }

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）。
    fun seed(server: McpServer) {
        if (seeded || _uiState.value.serverId.isNotBlank()) return
        seeded = true
        _uiState.value = server.toDetailUiState(false, server.id in oauth.authorizedServerIds.value, ::allocateHeaderId)
        _serverStatus.value = registry.serverStatuses.value[server.id]
    }

    private fun resetDiscoveredState() {
        _tools.value = emptyList()
        _connectionState.value = McpConnectionState.Idle
        _prompts.value = emptyList()
        _resources.value = emptyList()
        _skills.value = emptyList()
        _extrasLoading.value = false
        _extrasError.value = null
    }

    fun load(serverId: String) {
        if (!isBoundNodeActive()) return
        val prevId = _uiState.value.serverId
        loadJob?.cancel()
        refreshToolsJob?.cancel()
        refreshToolsJob = null
        refreshExtrasJob?.cancel()
        refreshExtrasJob = null
        _extrasLoading.value = false
        if (prevId.isNotBlank() && prevId != serverId) {
            resetDiscoveredState()
        }
        loadJob = viewModelScope.launch {
            val server = guarded("load getById(id=$serverId)", { e ->
                notify(formatMcpError(e, "读取 MCP 服务器失败"), AppSnackbarType.Error)
                null
            }) { mcpServerRepo.getById(serverId) } ?: return@launch
            if (!isBoundNodeActive()) return@launch
            val longTaskIds = guarded("load longTaskIds(id=$serverId)", { emptySet() }) {
                withTimeoutOrNull(5_000L) { toolSettingsRepo.mcpLongTaskServerIds.first() }.orEmpty()
            }
            if (!isBoundNodeActive()) return@launch
            val switched = _uiState.value.serverId.isNotBlank() && _uiState.value.serverId != server.id
            _uiState.value = server.toDetailUiState(server.id in longTaskIds, server.id in oauth.authorizedServerIds.value, ::allocateHeaderId)
            _serverStatus.value = registry.serverStatuses.value[server.id]
            val storedOverrides = guarded("load overrides(id=$serverId)", { emptyMap() }) {
                withTimeoutOrNull(5_000L) { descriptionRepo.overrides.first() }.orEmpty()
            }
            if (!isBoundNodeActive()) return@launch
            _overrides.update { storedOverrides + pendingDescriptions }
            if (switched || !server.enabled) {
                resetDiscoveredState()
            }
            if (server.enabled) refreshTools()
        }
    }

    fun refreshTools() {
        if (!isBoundNodeActive()) return
        val id = _uiState.value.serverId
        if (id.isBlank()) return
        refreshToolsJob?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            fun isCurrent(): Boolean = isBoundNodeActive() && refreshToolsJob === self && _uiState.value.serverId == id
            val server = guarded("refreshTools getById(id=$id)", { e ->
                if (isCurrent()) {
                    val msg = formatMcpError(e, "读取 MCP 服务器失败")
                    _tools.value = emptyList()
                    _connectionState.value = McpConnectionState.Failed
                    _serverStatus.value = McpServerStatus(errorMessage = msg)
                    notify(msg, AppSnackbarType.Error)
                }
                null
            }) { mcpServerRepo.getById(id) } ?: return@launch
            if (!isCurrent()) return@launch
            if (!server.enabled) {
                _tools.value = emptyList()
                _connectionState.value = McpConnectionState.Idle
                return@launch
            }
            _connectionState.value = McpConnectionState.Checking
            try {
                guarded("refreshTools listTools(id=$id)", { e ->
                    if (isCurrent()) {
                        _tools.value = emptyList()
                        _connectionState.value = McpConnectionState.Failed
                        _serverStatus.value = registry.serverStatuses.value[id] ?: McpServerStatus(errorMessage = e.message)
                    }
                }) {
                    val listed = registry.listTools(server)
                    if (!isCurrent()) return@launch
                    _tools.value = listed
                    _connectionState.value = McpConnectionState.Connected
                    _serverStatus.value = registry.serverStatuses.value[id]
                }
            } finally {
                if (refreshToolsJob === self && _connectionState.value == McpConnectionState.Checking) {
                    _connectionState.value = McpConnectionState.Idle
                }
            }
        }
        refreshToolsJob = job
        job.start()
    }

    // 主动强制刷新：清缓存与旧会话后立即重连探测。
    fun forceRefreshTools() {
        if (!isBoundNodeActive()) return
        val id = _uiState.value.serverId
        if (id.isBlank()) return
        runBestEffort("forceRefreshTools invalidate(id=$id)") { registry.invalidate(id) }
        refreshTools()
    }

    fun refreshExtras() {
        if (!isBoundNodeActive()) return
        val id = _uiState.value.serverId
        if (id.isBlank()) return
        refreshExtrasJob?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            fun isCurrent(): Boolean = isBoundNodeActive() && refreshExtrasJob === self && _uiState.value.serverId == id
            val server = guarded("refreshExtras getById(id=$id)", { e ->
                if (isCurrent()) {
                    val msg = formatMcpError(e, "读取 MCP 服务器失败")
                    _extrasError.value = msg
                    _extrasLoading.value = false
                    notify(msg, AppSnackbarType.Error)
                }
                null
            }) { mcpServerRepo.getById(id) } ?: return@launch
            if (!isCurrent()) return@launch
            if (!server.enabled) {
                _prompts.value = emptyList(); _resources.value = emptyList(); _skills.value = emptyList()
                _extrasLoading.value = false
                return@launch
            }
            _extrasLoading.value = true
            _extrasError.value = null
            val errors = mutableListOf<String>()
            suspend fun <T> fetch(label: String, set: (T) -> Unit, clear: () -> Unit, call: suspend () -> T) {
                guarded("refreshExtras $label(id=$id)", { e ->
                    if (isCurrent()) {
                        clear()
                        e.message?.let { errors += "$label：$it" }
                    }
                }) {
                    val result = call()
                    if (isCurrent()) set(result)
                }
            }
            try {
                fetch("提示模板", { _prompts.value = it }, { _prompts.value = emptyList() }) { registry.listPrompts(server) }
                if (!isCurrent()) return@launch
                fetch("资源", { _resources.value = it }, { _resources.value = emptyList() }) { registry.listResources(server) }
                if (!isCurrent()) return@launch
                fetch("技能", { _skills.value = it.skills }, { _skills.value = emptyList() }) { registry.listSkills(server) }
                if (isCurrent()) {
                    _extrasError.value = errors.takeIf { it.isNotEmpty() }?.joinToString("；")
                }
            } finally {
                if (refreshExtrasJob === self) _extrasLoading.value = false
            }
        }
        refreshExtrasJob = job
        job.start()
    }

    private suspend fun <T> withServerResult(op: String, block: suspend (McpServer) -> T): Result<T> {
        if (!isBoundNodeActive()) return Result.failure(IllegalStateException("节点已切换"))
        return guarded(op, { Result.failure(it) }) {
            val server = mcpServerRepo.getById(_uiState.value.serverId)
                ?: return Result.failure(IllegalStateException("MCP 服务不存在"))
            if (!isBoundNodeActive()) return Result.failure(IllegalStateException("节点已切换"))
            Result.success(block(server))
        }
    }

    suspend fun renderPrompt(name: String, args: Map<String, String>): Result<McpPromptResult> =
        withServerResult("renderPrompt") { registry.getPrompt(it, name, args) }

    suspend fun readResourcePreview(uri: String): Result<String> =
        withServerResult("readResourcePreview") { registry.readResource(it, uri).html }

    suspend fun readSkillFileVerified(uri: String, expectedSha256: String?): Result<McpReadSkillFileResult> =
        withServerResult("readSkillFileVerified") { registry.readSkillFile(it, uri, expectedSha256) }

    fun onNameChange(value: String) = _uiState.update { it.copy(name = value, nameError = null) }

    fun onTransportChange(transport: McpTransport) = _uiState.update { state ->
        val nextErr = when {
            transport == McpTransport.STDIO -> null
            state.url.isEmpty() -> state.urlError
            else -> validateHttpUrl(state.url, MCP_URL_LABEL)
        }
        state.copy(transport = transport, urlError = nextErr)
    }

    fun onUrlChange(value: String) {
        val sanitized = value.mcpSingleLine()
        _uiState.update { state ->
            val nextErr = if (state.transport == McpTransport.STDIO || sanitized.isEmpty()) null else validateHttpUrl(sanitized, MCP_URL_LABEL)
            state.copy(url = sanitized, urlError = nextErr)
        }
    }

    fun onAddHeader() = _uiState.update { it.copy(headers = it.headers + McpHeaderEntry(id = allocateHeaderId())) }
    fun onHeaderKeyChange(id: Long, key: String) = updateHeaders { list -> list.map { if (it.id == id) it.copy(key = key.mcpSingleLine()) else it } }
    fun onHeaderValueChange(id: Long, value: String) = updateHeaders { list -> list.map { if (it.id == id) it.copy(value = value.mcpSingleLine()) else it } }
    fun onRemoveHeader(id: Long) = updateHeaders { list -> list.filterNot { it.id == id } }

    private fun updateHeaders(transform: (List<McpHeaderEntry>) -> List<McpHeaderEntry>) {
        _uiState.update { current ->
            val updated = transform(current.headers)
            current.copy(headers = updated, headersJson = McpHeaderCodec.encode(updated))
        }
    }

    fun onEnabledChange(enabled: Boolean) {
        if (!isBoundNodeActive()) return
        val id = _uiState.value.serverId
        val previous = _uiState.value.enabled
        _uiState.update { it.copy(enabled = enabled) }
        if (id.isBlank()) return
        viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            val saved = guarded("onEnabledChange(id=$id,enabled=$enabled)", { e ->
                if (isBoundNodeActive()) {
                    _uiState.update { cur -> if (cur.serverId == id && cur.enabled == enabled) cur.copy(enabled = previous) else cur }
                    notify(formatMcpError(e, "更新启用状态失败"), AppSnackbarType.Error)
                }
                false
            }) {
                val server = mcpServerRepo.getById(id) ?: return@launch
                if (!isBoundNodeActive()) return@launch
                mcpServerRepo.upsert(server.copy(enabled = enabled))
                true
            }
            if (saved && isBoundNodeActive()) invalidateAndSyncTools("onEnabledChange", id, enabled)
        }
    }

    fun onLongTaskChange(enabled: Boolean) {
        if (!isBoundNodeActive()) return
        val id = _uiState.value.serverId
        val previous = _uiState.value.longTask
        _uiState.update { it.copy(longTask = enabled) }
        if (id.isBlank()) return
        viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            guarded("onLongTaskChange(id=$id,enabled=$enabled)", { e ->
                if (isBoundNodeActive()) {
                    _uiState.update { cur -> if (cur.serverId == id && cur.longTask == enabled) cur.copy(longTask = previous) else cur }
                    notify(formatMcpError(e, "更新长时任务设置失败"), AppSnackbarType.Error)
                }
            }) { toolSettingsRepo.setMcpLongTask(id, enabled) }
        }
    }

    fun onAuthorizeClick() {
        if (!isBoundNodeActive()) return
        val s = _uiState.value
        if (s.serverId.isBlank() || s.url.isBlank() || s.oauthBusy) return
        val urlErr = if (s.transport != McpTransport.STDIO) validateHttpUrl(s.url, MCP_URL_LABEL) else null
        if (urlErr != null) {
            _uiState.update { it.copy(urlError = urlErr) }
            notify(urlErr, AppSnackbarType.Error)
            return
        }
        _uiState.update { it.copy(oauthBusy = true) }
        viewModelScope.launch {
            if (!isBoundNodeActive()) {
                _uiState.update { it.copy(oauthBusy = false) }
                return@launch
            }
            val server = McpServer(
                id = s.serverId,
                name = s.name,
                transport = s.transport,
                url = s.url.trim(),
                command = s.command,
                args = s.args,
                headersJson = s.headersJson,
                enabled = s.enabled,
            )
            guarded("onAuthorizeClick(id=${s.serverId})", { e ->
                if (isBoundNodeActive()) {
                    val msg = formatMcpError(e, "发起 OAuth 失败")
                    _uiState.update { it.copy(oauthBusy = false, oauthError = msg) }
                    notify(msg, AppSnackbarType.Error)
                } else {
                    _uiState.update { it.copy(oauthBusy = false) }
                }
            }) {
                val authUrl = oauth.startAuthorization(server, _serverStatus.value?.authChallenge)
                _uiState.update { it.copy(oauthBusy = false, oauthError = null) }
                if (isBoundNodeActive()) _launchAuthUrl.tryEmit(authUrl)
            }
        }
    }

    fun onClearAuthClick() {
        if (!isBoundNodeActive()) return
        val id = _uiState.value.serverId
        if (id.isBlank()) return
        viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            val cleared = guarded("onClearAuthClick(id=$id)", { e ->
                if (isBoundNodeActive()) {
                    val msg = formatMcpError(e, "清除 OAuth 授权失败")
                    _uiState.update { it.copy(oauthError = msg) }
                    notify(msg, AppSnackbarType.Error)
                }
                false
            }) { oauth.clearToken(id); true }
            if (!cleared || !isBoundNodeActive()) return@launch
            _uiState.update { it.copy(oauthAuthorized = false, oauthError = null) }
            runBestEffort("onClearAuthClick post-clear(id=$id)") {
                registry.invalidate(id)
                if (_uiState.value.enabled) refreshTools()
            }
        }
    }

    // 保存配置：防重入 + 名称与 URL 严格校验（失败返回 false 并弹错不落库）。
    fun onSave(): Boolean {
        if (!isBoundNodeActive()) return false
        val s = _uiState.value
        if (s.saving) return false
        val trimmedName = s.name.trim()
        val trimmedUrl = s.url.trim()
        val nameErr = if (trimmedName.isEmpty()) "请填写 MCP 服务名称" else null
        val urlErr = if (s.transport != McpTransport.STDIO) validateHttpUrl(trimmedUrl, MCP_URL_LABEL) else null
        if (nameErr != null || urlErr != null) {
            _uiState.update { it.copy(nameError = nameErr, urlError = urlErr) }
            notify(nameErr ?: urlErr!!, AppSnackbarType.Error)
            return false
        }
        _uiState.update { it.copy(saving = true, nameError = null, urlError = null) }
        viewModelScope.launch {
            if (!isBoundNodeActive()) {
                _uiState.update { it.copy(saving = false) }
                return@launch
            }
            val server = McpServer(
                id = s.serverId,
                name = trimmedName,
                transport = s.transport,
                url = trimmedUrl,
                command = s.command,
                args = s.args,
                headersJson = s.headersJson,
                enabled = s.enabled,
            )
            val saved = try {
                guarded("onSave upsert(id=${s.serverId})", { e ->
                    if (isBoundNodeActive()) {
                        val msg = formatMcpError(e, "保存 MCP 服务器失败")
                        _uiState.update { it.applySaveFailure(s.serverId, msg) }
                        notify(msg, AppSnackbarType.Error)
                    }
                    false
                }) { mcpServerRepo.upsert(server); true }
            } finally {
                _uiState.update { it.copy(saving = false) }
            }
            if (!saved || !isBoundNodeActive()) return@launch
            _uiState.update { it.applySaveSuccess(s.serverId, s.name, s.url, trimmedName, trimmedUrl) }
            notify("已保存", AppSnackbarType.Success)
            invalidateAndSyncTools("onSave", s.serverId, s.enabled)
        }
        return true
    }

    fun onDelete() {
        if (!isBoundNodeActive()) return
        val id = _uiState.value.serverId
        viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            val deleted = guarded("onDelete(id=$id)", { e ->
                notify(formatMcpError(e, "删除 MCP 服务器失败"), AppSnackbarType.Error)
                false
            }) { mcpServerRepo.delete(id); true }
            if (!deleted || !isBoundNodeActive()) return@launch
            runBestEffort("onDelete invalidate(id=$id)") { registry.invalidate(id) }
            if (id.isNotBlank() && isBoundNodeActive()) {
                runBestEffort("onDelete clearLongTask(id=$id)") { toolSettingsRepo.setMcpLongTask(id, false) }
                runBestEffort("onDelete clearToken(id=$id)") { oauth.clearToken(id) }
            }
        }
    }

    fun onDescriptionChange(toolName: String, text: String) {
        _overrides.update { it + (toolName to text) }
        pendingDescriptions[toolName] = text
        saveJobs.remove(toolName)?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            delay(300)
            if (isBoundNodeActive()) {
                guarded("onDescriptionChange(tool=$toolName)", { e ->
                    notify(formatMcpError(e, "保存工具描述失败"), AppSnackbarType.Error)
                }) { descriptionRepo.setOverride(toolName, text) }
            }
            if (saveJobs[toolName] === coroutineContext[Job]) {
                if (pendingDescriptions[toolName] == text) pendingDescriptions.remove(toolName)
                saveJobs.remove(toolName)
            }
        }
        saveJobs[toolName] = job
        job.start()
    }

    override fun onCleared() {
        val pending = pendingDescriptions.toMap()
        pendingDescriptions.clear()
        saveJobs.values.forEach { it.cancel() }
        saveJobs.clear()
        if (pending.isNotEmpty() && isBoundNodeActive()) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                pending.forEach { (toolName, description) ->
                    if (!isBoundNodeActive()) return@launch
                    try {
                        descriptionRepo.setOverride(toolName, description)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(TAG, "onCleared flush description failed: tool=$toolName", e)
                    }
                }
            }
        }
        super.onCleared()
    }

    private fun invalidateAndSyncTools(op: String, id: String, enabled: Boolean) {
        runBestEffort("$op post-upsert(id=$id)") {
            registry.invalidate(id)
            if (enabled) refreshTools() else {
                _tools.value = emptyList(); _connectionState.value = McpConnectionState.Idle; _serverStatus.value = null
            }
        }
    }

    private companion object { const val TAG = "McpServerDetailViewModel" }
}
