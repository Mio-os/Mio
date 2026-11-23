package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.tool.ChannelStatus
import com.mine.mio.core.domain.tool.ChannelStatusProvider
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.KeepAliveControl
import com.mine.mio.core.plugin.InstalledPlugin
import com.mine.mio.core.plugin.PluginManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PluginPickerOption(val id: String, val label: String)

// 插件详情 VM：清单流直通 + 工具描述覆盖防抖落盘 + 插件私有配置/密钥/实体绑定读写 + 通道状态与保活权限引导 + 启停。
class PluginDetailViewModel(
    private val pluginManager: PluginManager,
    private val descriptionRepo: ToolDescriptionRepository,
    private val assistantRepo: AssistantRepository? = null,
    private val sessionRepo: SessionRepository? = null,
    private val channelStatusProvider: ChannelStatusProvider? = null,
    private val keepAliveControl: KeepAliveControl? = null,
    // IO 调度器可注入（测试落虚拟时钟；缺省真 IO——配置与启停是文件操作）
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    val plugins: StateFlow<List<InstalledPlugin>> = pluginManager.plugins

    val channelStatuses: StateFlow<Map<String, ChannelStatus>> =
        channelStatusProvider?.statuses ?: MutableStateFlow(emptyMap())

    val daemonState: StateFlow<DaemonState> =
        keepAliveControl?.daemonState ?: MutableStateFlow(DaemonState())

    private val _overrides = MutableStateFlow<Map<String, String>>(emptyMap())
    val overrides: StateFlow<Map<String, String>> = _overrides.asStateFlow()

    private val _configValues = MutableStateFlow<Map<String, String>>(emptyMap())
    val configValues: StateFlow<Map<String, String>> = _configValues.asStateFlow()

    private val _assistants = MutableStateFlow<List<PluginPickerOption>>(emptyList())
    val assistants: StateFlow<List<PluginPickerOption>> = _assistants.asStateFlow()

    private val _sessions = MutableStateFlow<List<PluginPickerOption>>(emptyList())
    val sessions: StateFlow<List<PluginPickerOption>> = _sessions.asStateFlow()

    private val _batteryIgnored = MutableStateFlow(false)
    val batteryIgnored: StateFlow<Boolean> = _batteryIgnored.asStateFlow()

    private val _notificationAllowed = MutableStateFlow(true)
    val notificationAllowed: StateFlow<Boolean> = _notificationAllowed.asStateFlow()

    private var saveJob: Job? = null
    private val settingSaveJobs = mutableMapOf<String, Job>()

    init {
        viewModelScope.launch {
            _overrides.value = descriptionRepo.overrides.first()
        }
        assistantRepo?.let { repo ->
            viewModelScope.launch {
                repo.assistants.collect { list ->
                    _assistants.value = list.map { PluginPickerOption(it.id, it.name.ifBlank { it.id }) }
                }
            }
        }
        sessionRepo?.let { repo ->
            viewModelScope.launch {
                repo.observeMainSessions().collect { list ->
                    _sessions.value = list.map { PluginPickerOption(it.id, it.title.ifBlank { it.id }) }
                }
            }
        }
        refreshKeepAliveStatus()
    }

    fun loadConfig(pluginId: String) {
        viewModelScope.launch {
            _configValues.value = withContext(io) { pluginManager.configValues(pluginId) }
        }
        refreshKeepAliveStatus()
    }

    fun refreshKeepAliveStatus() {
        val control = keepAliveControl ?: return
        _batteryIgnored.value = control.isBatteryOptimizationIgnored()
        _notificationAllowed.value = control.isNotificationAllowed()
        control.syncDaemonState()
    }

    fun onRequestBatteryOptimization() {
        keepAliveControl?.requestIgnoreBatteryOptimization()
    }

    fun onOpenNotificationSettings() {
        keepAliveControl?.openNotificationSettings()
    }

    fun onOpenAutoStartSettings() {
        keepAliveControl?.openAutoStartSettings()
    }

    fun onDescriptionChange(toolName: String, text: String) {
        _overrides.update { it + (toolName to text) }
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(300)
            descriptionRepo.setOverride(toolName, text)
        }
    }

    // 编辑配置项：立即回显；开关/下拉/实体绑定立即落盘，文本与密文按 key 防抖 300ms 落盘。
    fun onSettingChange(pluginId: String, key: String, value: String, immediate: Boolean = false) {
        _configValues.update { current ->
            if (value.isEmpty()) current - key else current + (key to value)
        }
        settingSaveJobs.remove(key)?.cancel()
        settingSaveJobs[key] = viewModelScope.launch {
            if (!immediate) delay(300)
            withContext(io) { pluginManager.setConfigValue(pluginId, key, value) }
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch { withContext(io) { pluginManager.setEnabled(id, enabled) } }
    }
}
