package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.DEFAULT_RESIDENT_TOOL_NAMES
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

/**
 * 本地工具集详情页（#67 升级版）：三个职责——
 * ① 组工具清单 + 可编辑「给模型的描述」（防抖落盘）；
 * ② 组级「入池」开关（池子准入：关 = 搜不到 + dispatcher 拒点名）；
 * ③ 工具级「常驻」开关（进上下文：关 = 下沉回池子靠 search_tools 揭示）。
 * 两组全局开关存 DataStore（null = 缺省：入池全组 / 常驻 = 默认名录），动过任一开关即固化为显式集合。
 */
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

    /** 入池组集合（null = 缺省全组开）。 */
    private val _pooledGroups = MutableStateFlow<Set<String>?>(null)
    val pooledGroups: StateFlow<Set<String>?> = _pooledGroups.asStateFlow()

    /** 常驻工具名集合（null = 缺省名录）。 */
    private val _residentNames = MutableStateFlow<Set<String>?>(null)
    val residentNames: StateFlow<Set<String>?> = _residentNames.asStateFlow()

    /** 展开态常驻集（null 代缺省名录）——UI 勾选态直接比对。 */
    val effectiveResidentNames: Set<String>
        get() = _residentNames.value ?: DEFAULT_RESIDENT_TOOL_NAMES

    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            _overrides.value = descriptionRepo.overrides.first()
            _pooledGroups.value = settingsRepo.pooledLocalGroups.first()
            _residentNames.value = settingsRepo.residentToolNames.first()
        }
    }

    /** 载入某工具组的工具清单。 */
    fun load(groupId: String) {
        _tools.value = catalog.all().filter { it.definition.source == ToolSource.LOCAL && it.definition.group == groupId }
    }

    /** 编辑某工具的「给模型的描述」：先更新内存态即时回显，再防抖落盘。 */
    fun onDescriptionChange(toolName: String, text: String) {
        _overrides.update { it + (toolName to text) }
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(300)
            descriptionRepo.setOverride(toolName, text)
        }
    }

    /**
     * 组级「入池」开关：null 缺省先展开成「全部本地组」再增删（固化 = 脱离缺省，新增组不再自动入池）。
     * 全部本地组从 catalog 现算——不维护第二份组清单。
     */
    fun onTogglePooled(groupId: String, pooled: Boolean) {
        viewModelScope.launch {
            val all = catalog.all()
                .filter { it.definition.source == ToolSource.LOCAL }
                .map { it.definition.group }
                .toSet()
            val current = _pooledGroups.value ?: all
            val next = if (pooled) current + groupId else current - groupId
            _pooledGroups.value = next
            settingsRepo.setPooledLocalGroups(next)
        }
    }

    /** 工具级「常驻」开关：null 缺省先展开成默认名录再增删（固化语义同上）。 */
    fun onToggleResident(toolName: String, resident: Boolean) {
        viewModelScope.launch {
            val current = _residentNames.value ?: DEFAULT_RESIDENT_TOOL_NAMES
            val next = if (resident) current + toolName else current - toolName
            _residentNames.value = next
            settingsRepo.setResidentToolNames(next)
        }
    }
}
