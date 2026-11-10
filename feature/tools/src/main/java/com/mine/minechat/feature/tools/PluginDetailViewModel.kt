package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.plugin.InstalledPlugin
import com.mine.minechat.core.plugin.PluginManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 插件详情 VM（2026-11-10 对齐本地工具详情）：清单流直通（页内按 id 现取）+ 工具描述覆盖（防抖落盘，
// 与本地工具同一张覆盖表——进请求体生效）+ 启停直达管理器（IO）。
// 卸载不在本页——收进插件列表行的三点菜单（PluginViewModel.uninstall）。
class PluginDetailViewModel(
    private val pluginManager: PluginManager,
    private val descriptionRepo: ToolDescriptionRepository,
    // IO 调度器可注入（测试落虚拟时钟；缺省真 IO——启停是文件操作）
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    val plugins: StateFlow<List<InstalledPlugin>> = pluginManager.plugins

    // 覆盖表（内存态）：键 = 工具名，值 = 覆盖描述；无覆盖不占键（输入框回 manifest 默认）
    private val _overrides = MutableStateFlow<Map<String, String>>(emptyMap())
    val overrides: StateFlow<Map<String, String>> = _overrides.asStateFlow()

    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            _overrides.value = descriptionRepo.overrides.first()
        }
    }

    // 编辑某工具的「给模型的描述」：先即时回显，再防抖落盘。
    fun onDescriptionChange(toolName: String, text: String) {
        _overrides.update { it + (toolName to text) }
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(300)
            descriptionRepo.setOverride(toolName, text)
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch { withContext(io) { pluginManager.setEnabled(id, enabled) } }
    }
}
