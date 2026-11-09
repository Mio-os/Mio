package com.mine.minechat.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.automation.engine.AutomationDispatcher
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.model.chatSelectable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 一个工具集（本地工具组）的人读面：组 id + 组内工具数
data class AutomationToolSet(val id: String, val toolCount: Int)

// 任务详情族 VM（详情 / 偏好设置 / 模型 / 预设 / 工具 五页共用，各页 load 同一 taskId）：
// 任务本体从热流按 id 现取 ⇒ 任一页写库后其余页自动跟随；写入口按「字段」拆开，
// 详情页改触发、偏好页改三件套互不覆盖。
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationTaskViewModel(
    private val repo: AutomationRepository,
    private val dispatcher: AutomationDispatcher,
    modelRepo: ModelRepository,
    presetRepo: PresetRepository,
    toolCatalog: ToolCatalog,
) : ViewModel() {

    private val taskId = MutableStateFlow<String?>(null)

    val task: StateFlow<AutomationTask?> = taskId
        .flatMapLatest { id ->
            if (id == null) flowOf(null) else repo.tasks.map { list -> list.firstOrNull { it.id == id } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // 模型候选（模型页清单；空 id = 跟随范围）
    val models: StateFlow<List<ModelInfo>> = modelRepo.models
        .map { it.chatSelectable() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 预设候选（预设页清单；空 id = 跟随范围）
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 本地工具集清单（工具页平铺开关；组集合稳定，构造期定格）
    val toolSets: List<AutomationToolSet> = toolCatalog.all()
        .filter { it.definition.source == ToolSource.LOCAL && it.definition.group.isNotBlank() }
        .groupBy { it.definition.group }
        .map { (group, tools) -> AutomationToolSet(id = group, toolCount = tools.size) }

    fun load(id: String) {
        taskId.value = id
    }

    fun toggleEnabled(enabled: Boolean) = update { it.copy(enabled = enabled) }

    fun runNow() {
        task.value?.let { dispatcher.runNow(it.id) }
    }

    fun delete(onDeleted: () -> Unit) {
        val current = task.value ?: return
        viewModelScope.launch {
            repo.delete(current.id)
            onDeleted()
        }
    }

    // 详情页六档开关：整组替换（开关语义 = 该档在/不在集合里）
    fun saveTriggers(triggers: List<AutomationTrigger>) = update { it.copy(triggers = triggers) }

    fun setModel(modelId: String) = update { it.copy(modelId = modelId) }

    fun setPreset(presetId: String) = update { it.copy(presetId = presetId) }

    fun setToolGroups(groups: List<String>) = update { it.copy(toolGroups = groups) }

    private fun update(block: (AutomationTask) -> AutomationTask) {
        val current = task.value ?: return
        viewModelScope.launch { repo.upsert(block(current).copy(updatedAt = System.currentTimeMillis())) }
    }
}
