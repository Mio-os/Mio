package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 本地工具集详情页 VM：展示该组工具（名称 + 可编辑「给模型的描述」+ 禁用/常驻两开关），编辑防抖落盘、进请求体生效。
class LocalToolsDetailViewModel(
    private val catalog: ToolCatalog,
    private val descriptionRepo: ToolDescriptionRepository,
    private val settingsRepo: ToolSettingsRepository,
) : ViewModel() {

    private val _tools = MutableStateFlow<List<Tool>>(emptyList())
    val tools: StateFlow<List<Tool>> = _tools.asStateFlow()

    // 覆盖表（内存态）：键 = 工具名，值 = 覆盖描述；无覆盖不占键（输入框回内置默认）
    private val _overrides = MutableStateFlow<Map<String, String>>(emptyMap())
    val overrides: StateFlow<Map<String, String>> = _overrides.asStateFlow()

    // per-tool 禁用集（禁用 = 池外搜不到 + 点名被拒）
    private val _disabled = MutableStateFlow<Set<String>>(emptySet())
    val disabled: StateFlow<Set<String>> = _disabled.asStateFlow()

    // 常驻例外集（无论勾组与否恒进上下文）
    private val _residentExtra = MutableStateFlow<Set<String>>(emptySet())
    val residentExtra: StateFlow<Set<String>> = _residentExtra.asStateFlow()

    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            _overrides.value = descriptionRepo.overrides.first()
        }
        viewModelScope.launch {
            settingsRepo.disabledToolNames.collect { _disabled.value = it }
        }
        viewModelScope.launch {
            settingsRepo.residentExtraToolNames.collect { _residentExtra.value = it }
        }
    }

    // 载入某工具组的工具清单。
    fun load(groupId: String) {
        _tools.value = catalog.all().filter { it.definition.source == ToolSource.LOCAL && it.definition.group == groupId }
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

    // 开/关某工具的禁用：先即时回显，再落盘（下一步生成即生效）。
    fun setDisabled(toolName: String, disabled: Boolean) {
        _disabled.update { if (disabled) it + toolName else it - toolName }
        viewModelScope.launch { settingsRepo.setToolDisabled(toolName, disabled) }
    }

    // 开/关某工具的常驻例外：先即时回显，再落盘。
    fun setResidentExtra(toolName: String, resident: Boolean) {
        _residentExtra.update { if (resident) it + toolName else it - toolName }
        viewModelScope.launch { settingsRepo.setToolResidentExtra(toolName, resident) }
    }
}
