package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 本地工具集详情页 VM：展示该组工具（名称 + 可编辑「给模型的描述」），编辑防抖落盘、进请求体生效。
// per-tool 禁用/常驻两开关（D7）已于 2026-11-10 退役：所有工具存在即可搜，常驻 = 助手/会话勾选组。
class LocalToolsDetailViewModel(
    private val catalog: ToolCatalog,
    private val descriptionRepo: ToolDescriptionRepository,
) : ViewModel() {

    private val _tools = MutableStateFlow<List<Tool>>(emptyList())
    val tools: StateFlow<List<Tool>> = _tools.asStateFlow()

    // 覆盖表（内存态）：键 = 工具名，值 = 覆盖描述；无覆盖不占键（输入框回内置默认）
    private val _overrides = MutableStateFlow<Map<String, String>>(emptyMap())
    val overrides: StateFlow<Map<String, String>> = _overrides.asStateFlow()

    private val saveJobs = mutableMapOf<String, Job>()

    init {
        viewModelScope.launch {
            val stored = descriptionRepo.overrides.first()
            _overrides.update { stored + it }
        }
    }

    // 载入某工具组的工具清单（先同步读缓存，再异步对齐当前节点最新目录）。
    fun load(groupId: String) {
        _tools.value = catalog.all().filter { it.definition.source == ToolSource.LOCAL && it.definition.group == groupId }
        viewModelScope.launch {
            runCatching { catalog.currentTools() }
                .onSuccess { latest ->
                    _tools.value = latest.filter { it.definition.source == ToolSource.LOCAL && it.definition.group == groupId }
                }
                .onFailure { err -> MineLog.w("LocalToolsDetailVM", "刷新工具组 $groupId 失败: ${err.message}") }
        }
    }

    override fun onCleared() {
        val pending = saveJobs.keys.associateWith { _overrides.value.getValue(it) }
        if (pending.isNotEmpty()) {
            CoroutineScope(Dispatchers.IO).launch {
                pending.forEach { (toolName, description) -> descriptionRepo.setOverride(toolName, description) }
            }
        }
    }

    // 编辑某工具的「给模型的描述」：先即时回显，再防抖落盘。
    fun onDescriptionChange(toolName: String, text: String) {
        _overrides.update { it + (toolName to text) }
        saveJobs.remove(toolName)?.cancel()
        saveJobs[toolName] = viewModelScope.launch {
            delay(300)
            descriptionRepo.setOverride(toolName, text)
            saveJobs.remove(toolName)
        }
    }
}
