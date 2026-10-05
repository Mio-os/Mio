package com.mine.minechat.feature.regex

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.prompt.regex.StRegexMapper
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import java.util.UUID

/**
 * 正则脚本列表页 VM：同一页面服务 组详情 / 助手级 / 预设级 三个入口
 * （路由参数 groupId / ownerAssistantId / presetId 区分，互斥传参，优先级 presetId > groupId > ownerAssistantId）。
 * 正则无明细子表，列表 Flow 即完整对象，启停可直接 copy 回写（不像世界书需防条目清空）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RegexViewModel(
    private val regexRepo: RegexRepository,
    private val groupRepo: RegexGroupRepository,
) : ViewModel() {

    /** 当前归属：presetId 非空=预设内置；groupId 非空=全局组详情；ownerAssistantId 非空=助手私有；皆空=遗留全局库。 */
    private data class Ownership(
        val ownerAssistantId: String? = null,
        val presetId: String? = null,
        val groupId: String? = null,
    )

    private val ownership = MutableStateFlow(Ownership())
    private val groupName = MutableStateFlow("")

    val uiState: StateFlow<RegexUiState> = combine(
        ownership.flatMapLatest { own ->
            val source = when {
                own.presetId != null -> regexRepo.observeByPreset(own.presetId)
                own.groupId != null -> regexRepo.observeByGroup(own.groupId)
                own.ownerAssistantId != null -> regexRepo.observeByOwner(own.ownerAssistantId)
                else -> regexRepo.globalScripts
            }
            source.map { it to levelOf(own) }
        },
        groupName,
    ) { (scripts, level), name ->
        RegexUiState(scripts = scripts, level = level, groupName = name)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RegexUiState())

    /** 绑定路由参数（Screen 的 LaunchedEffect 调用）；组详情顺带取组名作标题。 */
    fun load(ownerAssistantId: String?, presetId: String?, groupId: String?) {
        ownership.value = Ownership(ownerAssistantId, presetId, groupId)
        if (groupId != null) {
            viewModelScope.launch { groupName.value = groupRepo.getById(groupId)?.name.orEmpty() }
        }
    }

    private fun levelOf(own: Ownership) = when {
        own.presetId != null -> RegexLevel.PRESET
        own.groupId != null -> RegexLevel.GROUP
        own.ownerAssistantId != null -> RegexLevel.ASSISTANT
        else -> RegexLevel.GLOBAL
    }

    /** 当前入口的归属作用域：预设页 PRESET，助手页 SCOPED，组详情 / 全局页 GLOBAL。 */
    private fun ownerScope() = when (levelOf(ownership.value)) {
        RegexLevel.PRESET -> RegexScope.PRESET
        RegexLevel.ASSISTANT -> RegexScope.SCOPED
        RegexLevel.GROUP, RegexLevel.GLOBAL -> RegexScope.GLOBAL
    }

    /** 新建空脚本落库（名称留空回落「新建脚本」，对齐 MR），onCreated 回传新 id 供进编辑器。 */
    fun onCreate(name: String, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        val newId = UUID.randomUUID().toString()
        val own = ownership.value
        regexRepo.upsert(
            RegexScript(
                id = newId,
                name = name.trim().ifBlank { "新建脚本" },
                ownerAssistantId = own.ownerAssistantId,
                presetId = own.presetId,
                groupId = own.groupId,
                scope = ownerScope(),
                findRegex = "",
            )
        )
        onCreated(newId)
    }

    /**
     * 导入 ST 正则 JSON（Screen 已完成文件读取与 JsonElement 解析，失败静默不进此方法）。
     * 一个文件可含多条（regex_scripts 数组）；归属随当前入口（组详情则挂到该组）。
     */
    fun onImport(root: JsonElement, fallbackName: String) = viewModelScope.launch {
        val own = ownership.value
        StRegexMapper
            .mapMany(root, fallbackName.trim().ifBlank { "导入脚本" })
            .forEach { script ->
                regexRepo.upsert(
                    script.copy(
                        ownerAssistantId = own.ownerAssistantId,
                        presetId = own.presetId,
                        groupId = own.groupId,
                        scope = ownerScope(),
                    )
                )
            }
    }

    /** 卡片 Switch 启停切换（disabled 取反回写）。 */
    fun onToggleDisabled(id: String) = viewModelScope.launch {
        val script = uiState.value.scripts.firstOrNull { it.id == id } ?: return@launch
        regexRepo.upsert(script.copy(disabled = !script.disabled))
    }

    /** 删除脚本（FK 级联删助手引用连接行；预设级由 preset_id 列隔离，逐 id 删互不牵连）。 */
    fun onDelete(id: String) = viewModelScope.launch { regexRepo.delete(id) }
}
