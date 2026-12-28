package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.KeepAliveControl
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PluginPickerOption(val id: String, val label: String)

// 插件详情 VM：清单流直通 + 工具描述覆盖防抖落盘 + 插件私有配置/密钥/实体绑定读写 + 后台运行态与保活引导 + 启停。
class PluginDetailViewModel(
    private val pluginManager: PluginStore,
    private val descriptionRepo: ToolDescriptionRepository,
    private val assistantRepo: AssistantRepository? = null,
    private val sessionRepo: SessionRepository? = null,
    private val runtimeStatusProvider: PluginRuntimeStatusProvider? = null,
    private val keepAliveControl: KeepAliveControl? = null,
    // IO 调度器可注入（测试落虚拟时钟；缺省真 IO——配置与启停是文件操作）
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val boundNodeId: String? = serverNodes?.activeState?.value?.activeNodeId
    private fun isBoundNodeActive(): Boolean =
        boundNodeId == null || serverNodes?.activeState?.value?.activeNodeId == boundNodeId

    val plugins: StateFlow<List<InstalledPlugin>> = pluginManager.plugins

    val runtimeStatuses: StateFlow<Map<String, PluginRuntimeStatus>> =
        runtimeStatusProvider?.statuses ?: MutableStateFlow(emptyMap())

    val daemonState: StateFlow<DaemonState> =
        keepAliveControl?.daemonState ?: MutableStateFlow(DaemonState())

    val isLocalAndroidNode: StateFlow<Boolean> = serverNodes?.activeState
        ?.map { it.activeNodeId == com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID }
        ?.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            serverNodes.activeState.value.activeNodeId == com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID,
        ) ?: MutableStateFlow(true)

    private val _overrides = MutableStateFlow<Map<String, String>>(emptyMap())
    val overrides: StateFlow<Map<String, String>> = _overrides.asStateFlow()

    private val _configValues = MutableStateFlow<Map<String, String>>(emptyMap())
    val configValues: StateFlow<Map<String, String>> = _configValues.asStateFlow()

    private val _assistants = MutableStateFlow<List<PluginPickerOption>>(emptyList())
    val assistants: StateFlow<List<PluginPickerOption>> = _assistants.asStateFlow()

    private val _sessions = MutableStateFlow<List<PluginPickerOption>>(emptyList())
    val sessions: StateFlow<List<PluginPickerOption>> = _sessions.asStateFlow()

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    private var loadConfigJob: Job? = null
    private val saveJobs = mutableMapOf<String, Job>()
    private val pendingDescriptions = mutableMapOf<String, String>()
    private val settingSaveJobs = mutableMapOf<Pair<String, String>, Job>()
    private val pendingSettings = mutableMapOf<Pair<String, String>, String>()

    init {
        viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            try {
                val stored = descriptionRepo.overrides.first()
                if (!isBoundNodeActive()) return@launch
                _overrides.update { stored + it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "读取插件工具描述覆盖失败", e)
            }
        }
        assistantRepo?.let { repo ->
            viewModelScope.launch {
                repo.assistants
                    .catch { e ->
                        MineLog.w(TAG, "观察助手选项流失败", e)
                        emit(emptyList())
                    }
                    .collect { list ->
                        if (!isBoundNodeActive()) return@collect
                        _assistants.value = list.map { PluginPickerOption(it.id, it.name.ifBlank { it.id }) }
                    }
            }
        }
        sessionRepo?.let { repo ->
            viewModelScope.launch {
                repo.observeMainSessions()
                    .catch { e ->
                        MineLog.w(TAG, "观察会话选项流失败", e)
                        emit(emptyList())
                    }
                    .collect { list ->
                        if (!isBoundNodeActive()) return@collect
                        _sessions.value = list.map { PluginPickerOption(it.id, it.title.ifBlank { it.id }) }
                    }
            }
        }
        refreshKeepAliveStatus()
    }

    fun loadConfig(pluginId: String) {
        if (!isBoundNodeActive()) return
        loadConfigJob?.cancel()
        _configValues.value = emptyMap()
        loadConfigJob = viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            try {
                val loaded = withContext(io) { pluginManager.configValues(pluginId) }
                if (!isBoundNodeActive()) return@launch
                _configValues.value = loaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "读取插件配置失败: pluginId=$pluginId", e)
                notifyError(e, "读取插件配置失败")
            }
        }
        refreshKeepAliveStatus()
    }

    fun refreshKeepAliveStatus() {
        if (serverNodes?.activeState?.value?.isRemote == true) return
        try {
            keepAliveControl?.syncDaemonState()
        } catch (e: Exception) {
            MineLog.w(TAG, "同步后台守护状态失败", e)
        }
    }

    fun onDescriptionChange(toolName: String, text: String) {
        _overrides.update { it + (toolName to text) }
        pendingDescriptions[toolName] = text
        saveJobs.remove(toolName)?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            delay(300)
            if (isBoundNodeActive()) {
                try {
                    descriptionRepo.setOverride(toolName, text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "保存插件工具描述失败: tool=$toolName", e)
                    notifyError(e, "保存工具描述失败")
                }
            }
            if (saveJobs[toolName] === coroutineContext[Job]) {
                if (pendingDescriptions[toolName] == text) pendingDescriptions.remove(toolName)
                saveJobs.remove(toolName)
            }
        }
        saveJobs[toolName] = job
        job.start()
    }

    fun onSettingChange(pluginId: String, key: String, value: String, immediate: Boolean = false) {
        _configValues.update { current ->
            if (value.isEmpty()) current - key else current + (key to value)
        }
        val mapKey = pluginId to key
        pendingSettings[mapKey] = value
        settingSaveJobs.remove(mapKey)?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            if (!immediate) delay(300)
            if (isBoundNodeActive()) {
                try {
                    withContext(io) { pluginManager.setConfigValue(pluginId, key, value) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "保存插件配置项失败: pluginId=$pluginId, key=$key", e)
                    notifyError(e, "保存插件配置失败")
                }
            }
            if (settingSaveJobs[mapKey] === coroutineContext[Job]) {
                if (pendingSettings[mapKey] == value) pendingSettings.remove(mapKey)
                settingSaveJobs.remove(mapKey)
            }
        }
        settingSaveJobs[mapKey] = job
        job.start()
    }

    fun setEnabled(id: String, enabled: Boolean) {
        if (!isBoundNodeActive()) return
        viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            try {
                withContext(io) { pluginManager.setEnabled(id, enabled) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "切换插件启停失败: id=$id, enabled=$enabled", e)
                notifyError(e, "更新插件状态失败")
            }
        }
    }

    fun setUiEnabled(id: String, enabled: Boolean) {
        if (!isBoundNodeActive()) return
        viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            try {
                withContext(io) { pluginManager.setUiEnabled(id, enabled) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "切换插件 UI 开关失败: id=$id, enabled=$enabled", e)
                notifyError(e, "更新插件界面开关失败")
            }
        }
    }

    override fun onCleared() {
        val descriptions = pendingDescriptions.toMap()
        val settings = pendingSettings.toMap()
        pendingDescriptions.clear()
        pendingSettings.clear()
        saveJobs.values.forEach { it.cancel() }
        saveJobs.clear()
        settingSaveJobs.values.forEach { it.cancel() }
        settingSaveJobs.clear()
        if ((descriptions.isNotEmpty() || settings.isNotEmpty()) && isBoundNodeActive()) {
            CoroutineScope(SupervisorJob() + io).launch {
                descriptions.forEach { (toolName, description) ->
                    if (!isBoundNodeActive()) return@launch
                    try {
                        descriptionRepo.setOverride(toolName, description)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(TAG, "onCleared 冲刷插件工具描述失败: tool=$toolName", e)
                    }
                }
                settings.forEach { (pair, value) ->
                    if (!isBoundNodeActive()) return@launch
                    val (pluginId, key) = pair
                    try {
                        pluginManager.setConfigValue(pluginId, key, value)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(TAG, "onCleared 冲刷插件配置项失败: pluginId=$pluginId, key=$key", e)
                    }
                }
            }
        }
        super.onCleared()
    }

    private fun notifyError(error: Throwable, fallback: String) {
        if (!isBoundNodeActive()) return
        val detail = error.message?.trim().orEmpty()
        _events.tryEmit(AppSnackbarNotice(detail.ifEmpty { fallback }, AppSnackbarType.Error))
    }

    private companion object {
        const val TAG = "PluginDetailViewModel"
    }
}
