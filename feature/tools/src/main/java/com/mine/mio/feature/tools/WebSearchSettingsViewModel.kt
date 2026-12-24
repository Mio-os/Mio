package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.WebSearchRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchEngine
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.validateWebSearchInstanceUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

class WebSearchSettingsViewModel(
    private val repository: WebSearchSettingsRepository,
    private val search: WebSearchRepository,
    private val catalog: ToolCatalog,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {
    private val boundNodeId: String? = serverNodes?.activeState?.value?.activeNodeId
    private fun isBoundNodeActive(): Boolean =
        boundNodeId == null || serverNodes?.activeState?.value?.activeNodeId == boundNodeId

    private val mutableState = MutableStateFlow(WebSearchSettingsUiState())
    val state = mutableState.asStateFlow()
    private val enableFailures = Channel<Unit>(Channel.CONFLATED)
    val enableErrors = enableFailures.receiveAsFlow()
    private var enableWrite: Job? = null

    fun load(id: String?, engine: WebSearchEngine?) {
        if (!mutableState.value.loading || !isBoundNodeActive()) return
        viewModelScope.launch {
            try {
                val services = try {
                    kotlinx.coroutines.withTimeoutOrNull(5_000L) { repository.settings.first().services }
                        ?: run {
                            MineLog.w(TAG, "读取搜索服务配置超时: id=$id")
                            if (isBoundNodeActive()) {
                                mutableState.value = WebSearchSettingsUiState(
                                    draft = null,
                                    creating = id == null,
                                    loading = false,
                                    status = "加载搜索服务配置超时，请重试",
                                )
                            }
                            return@launch
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "读取搜索服务配置失败: id=$id", e)
                    if (isBoundNodeActive()) {
                        val detail = e.message?.trim().orEmpty()
                        mutableState.value = WebSearchSettingsUiState(
                            draft = null,
                            creating = id == null,
                            loading = false,
                            status = if (detail.isNotEmpty()) "加载失败：$detail" else "加载搜索服务配置失败，请重试",
                        )
                    }
                    return@launch
                }
                if (!isBoundNodeActive()) return@launch
                val draft = if (id != null) services.firstOrNull { it.id == id } else engine?.let {
                    val prefix = "${it.name.lowercase()}_search"
                    val used = services.mapTo(hashSetOf()) { service -> service.toolName }
                    val name = generateSequence(1) { n -> n + 1 }
                        .map { n -> if (n == 1) prefix else "${prefix}_$n" }
                        .first { candidate -> candidate !in used && catalog.findByName(candidate) == null }
                    WebSearchService(UUID.randomUUID().toString(), name, "${it.label} 搜索", WebSearchConnection(it))
                }
                mutableState.value = WebSearchSettingsUiState(draft, id == null, loading = false)
            } finally {
                if (!isBoundNodeActive()) {
                    mutableState.update { it.copy(loading = false) }
                }
            }
        }
    }

    fun onEdit(transform: (WebSearchService) -> WebSearchService) {
        mutableState.update { old ->
            if (old.busy) old else old.copy(draft = old.draft?.let(transform), status = null)
        }
    }

    fun onSave() = runOperation { service, creating ->
        val clean = service.copy(
            toolName = service.toolName.trim(),
            displayName = service.displayName.trim(),
            connection = service.connection.copy(instanceUrl = service.connection.instanceUrl.trim()),
        )
        val urlError = validateWebSearchInstanceUrl(clean.connection.engine, clean.connection.instanceUrl)
        require(urlError == null) { urlError.orEmpty() }
        if (creating) require(catalog.findByName(clean.toolName) == null) { "工具标识符已存在" }
        enableWrite?.join()
        if (!isBoundNodeActive()) return@runOperation null
        repository.save(clean, creating)
        mutableState.update { it.copy(finished = true) }
        null
    }

    fun onSetEnabled(enabled: Boolean) {
        val current = mutableState.value
        val service = current.draft ?: return
        if (current.busy || service.enabled == enabled) return
        setDraftEnabled(enabled)
        if (current.creating || enableWrite?.isActive == true) return

        enableWrite = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            // 开关即时提交，返回列表时让已经接受的切换完成。
            withContext(NonCancellable) { persistEnabled(service.id, service.enabled) }
        }
    }

    private fun setDraftEnabled(enabled: Boolean) {
        mutableState.update { it.copy(draft = it.draft?.copy(enabled = enabled)) }
    }

    private suspend fun persistEnabled(id: String, initialEnabled: Boolean) {
        var persisted = initialEnabled
        while (true) {
            if (!isBoundNodeActive()) return
            val desired = mutableState.value.draft?.enabled ?: return
            if (desired == persisted) return
            try {
                if (!isBoundNodeActive()) return
                repository.setServiceEnabled(id, desired)
                persisted = desired
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "切换搜索服务启用状态失败: id=$id, desired=$desired", e)
                if (isBoundNodeActive() && mutableState.value.draft?.enabled == desired) {
                    setDraftEnabled(persisted)
                    enableFailures.trySend(Unit)
                }
                return
            }
        }
    }

    fun onTest() = runOperation { service, _ ->
        val urlError = validateWebSearchInstanceUrl(service.connection.engine, service.connection.instanceUrl)
        if (urlError != null) return@runOperation urlError
        val cleanConn = service.connection.copy(instanceUrl = service.connection.instanceUrl.trim())
        val response = search.search(cleanConn, "Android Developers Kotlin", 1)
        if (!isBoundNodeActive()) return@runOperation null
        response.error ?: response.results.firstOrNull()?.let { "搜索成功：${it.title}" } ?: "搜索成功，未返回结果"
    }

    private fun runOperation(action: suspend (WebSearchService, Boolean) -> String?) {
        if (!isBoundNodeActive()) return
        val current = mutableState.value
        val draft = current.draft ?: return
        if (current.busy) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            if (!isBoundNodeActive()) {
                mutableState.update { it.copy(busy = false) }
                return@launch
            }
            val status = try {
                action(draft, current.creating)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                e.message ?: "请检查搜索服务配置"
            } catch (e: Exception) {
                MineLog.w(TAG, "搜索服务操作失败", e)
                e.message?.takeIf { it.isNotBlank() } ?: "操作失败，请检查搜索服务配置"
            }
            mutableState.update { it.copy(busy = false, status = if (isBoundNodeActive()) status else it.status) }
        }
    }

    private companion object {
        const val TAG = "WebSearchSettingsVM"
    }
}
