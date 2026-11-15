package com.mine.minechat.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.STORY_PRESET_ID
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
import com.mine.minechat.core.model.TavernPreset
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

// 任务详情页 = 配置页（2026-11-10 收口）：本 VM 供详情页与工具页一站式读写全轴——
// 执行类型 / 范围（含目标）/ 模型 / 预设 / 工具 / 触发器 / 启停，各写入口按字段拆开互不覆盖。
// 不持有「运行/删除」入口：启用即交给调度器生命周期，删除归列表页三点菜单。
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationTaskViewModel(
    private val repo: AutomationRepository,
    assistantRepo: AssistantRepository,
    modelRepo: ModelRepository,
    presetRepo: PresetRepository,
) : ViewModel() {

    private val taskId = MutableStateFlow<String?>(null)

    val task: StateFlow<AutomationTask?> = taskId
        .flatMapLatest { id ->
            if (id == null) flowOf(null) else repo.tasks.map { list -> list.firstOrNull { it.id == id } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // 模型候选（初值取快照，消灭首帧空清单——聊天页同口径）
    val models: StateFlow<List<ModelInfo>> = modelRepo.models
        .map { it.chatSelectable() }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            modelRepo.modelsSnapshot().chatSelectable(),
        )

    val imageModels: StateFlow<List<ModelInfo>> = modelRepo.models
        .map { models -> models.filter { it.type == ModelType.IMAGE } }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            modelRepo.modelsSnapshot().filter { it.type == ModelType.IMAGE },
        )

    // 预设候选
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 范围选择器的目标候选：全部助手（系统代理不显）
    val assistants: StateFlow<List<Assistant>> = assistantRepo.assistants
        .map { list -> list.filterNot { it.id == SYSTEM_ASSISTANT_ID } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun load(id: String) {
        taskId.value = id
    }

    fun toggleEnabled(enabled: Boolean) = update { it.copy(enabled = enabled) }

    internal fun saveTrigger(form: TriggerFormState, kind: TriggerKind) = update { task ->
        val replacement = buildTriggers(form).triggers.firstOrNull { it.kind() == kind }
        val triggers = task.triggers.toMutableList()
        val index = triggers.indexOfFirst { it.kind() == kind }
        triggers.removeAll { it.kind() == kind }
        if (replacement != null) triggers.add(if (index < 0) triggers.size else index, replacement)
        task.copy(triggers = triggers, nextFireAt = task.nextFireAt.takeIf { task.triggers == triggers })
    }

    // 四轴写入口（各改各的字段）
    fun setAction(action: AutomationAction) = update {
        if (it.action == action) it else it.copy(
            action = action,
            modelId = "",
            presetId = if (action == AutomationAction.STORY_SCENE) STORY_PRESET_ID else "",
            triggers = if (action == AutomationAction.MEMORY_CONSOLIDATE && it.triggers.isEmpty()) {
                listOf(AutomationTrigger.Rounds(6))
            } else it.triggers,
            nextFireAt = null,
        )
    }

    fun setExecution(execution: ExecutionKind) = update { it.copy(execution = execution) }

    fun setModel(modelId: String) = update {
        if (it.action == AutomationAction.REPLY_IMAGE && modelId.isNotBlank() && imageModels.value.none { model -> model.id == modelId }) it
        else it.copy(modelId = modelId)
    }

    fun setPreset(presetId: String) = update { it.copy(presetId = presetId) }

    // 工具组开关（工具页七分区回调）：开 = 追加去重，关 = 移除
    fun toggleToolGroup(groupId: String, enabled: Boolean) = update {
        it.copy(
            toolGroups = if (enabled) (it.toolGroups + groupId).distinct() else it.toolGroups - groupId,
        )
    }

    // 切范围清目标（跨类型 id 不通用）
    fun setAnchorType(anchorType: String) =
        update { if (it.anchorType == "SESSION") it else it.copy(anchorType = anchorType, anchorId = "") }

    fun setAnchorId(anchorId: String) = update { if (it.anchorType == "SESSION") it else it.copy(anchorId = anchorId) }

    private fun update(block: (AutomationTask) -> AutomationTask) {
        val id = taskId.value ?: return
        viewModelScope.launch {
            val current = repo.getById(id) ?: return@launch
            repo.upsert(block(current).copy(updatedAt = System.currentTimeMillis()))
        }
    }
}