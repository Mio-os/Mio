package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.validateHttpUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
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
        .catch { e ->
            MineLog.w(TAG, "observe mcp servers failed", e)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val servers: StateFlow<List<McpServer>> = rawServers
        .map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val loaded: StateFlow<Boolean> = rawServers
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val connectionStates: StateFlow<Map<String, McpConnectionState>> = registry.connectionStates
    val serverStatuses: StateFlow<Map<String, McpServerStatus>> = registry.serverStatuses

    private val _editorSaving = MutableStateFlow(false)
    val editorSaving: StateFlow<Boolean> = _editorSaving.asStateFlow()

    private val _editorError = MutableStateFlow<String?>(null)
    val editorError: StateFlow<String?> = _editorError.asStateFlow()

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    private var refreshJob: Job? = null

    private fun notify(text: String, type: AppSnackbarType) {
        _events.tryEmit(AppSnackbarNotice(text, type))
    }

    fun clearEditorError() {
        _editorError.value = null
    }

    // 已连上服务器的工具数（同步读缓存）。
    fun toolCounts(): Map<String, Int> = registry.cachedToolCounts()

    // 试连所有启用 server（刷新两态图标），并行互不阻塞，重刷时自动取消上一轮在途探测。
    fun refresh() {
        refreshJob?.cancel()
        val enabled = servers.value.filter { it.enabled }
        if (enabled.isEmpty()) return
        refreshJob = viewModelScope.launch {
            coroutineScope {
                enabled.forEach { server ->
                    launch {
                        try {
                            registry.check(server)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            MineLog.w(TAG, "refresh mcp server failed: id=${server.id}", e)
                        }
                    }
                }
            }
        }
    }

    // 保存新建/编辑服务器：先做防重入与前置校验，落库成功即刻经 onSuccess 关闭弹窗，随后后台失效并探测。
    fun upsert(server: McpServer, onSuccess: () -> Unit = {}) {
        if (_editorSaving.value) return
        val clean = server.copy(
            name = server.name.trim(),
            url = server.url.trim(),
        )
        val validationError = when {
            clean.name.isEmpty() -> "请填写 MCP 服务名称"
            clean.transport != McpTransport.STDIO -> validateHttpUrl(clean.url, MCP_URL_LABEL)
            else -> null
        }
        if (validationError != null) {
            _editorError.value = validationError
            notify(validationError, AppSnackbarType.Error)
            return
        }
        _editorSaving.value = true
        _editorError.value = null
        viewModelScope.launch {
            val saved = try {
                mcpServerRepo.upsert(clean)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "upsert mcp server failed: id=${clean.id}", e)
                val message = formatMcpError(e, "保存 MCP 服务器失败")
                _editorError.value = message
                notify(message, AppSnackbarType.Error)
                false
            } finally {
                _editorSaving.value = false
            }
            if (!saved) return@launch
            onSuccess()
            try {
                registry.invalidate(clean.id)
                if (clean.enabled) registry.check(clean)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "post-save mcp check failed: id=${clean.id}", e)
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            try {
                mcpServerRepo.delete(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "delete mcp server failed: id=$id", e)
                notify(formatMcpError(e, "删除 MCP 服务器失败"), AppSnackbarType.Error)
                return@launch
            }
            try {
                registry.invalidate(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "invalidate deleted mcp server failed: id=$id", e)
            }
            try {
                oauth.clearToken(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "clear oauth token after delete failed: id=$id", e)
            }
        }
    }

    private companion object {
        const val TAG = "McpServersViewModel"
    }
}
