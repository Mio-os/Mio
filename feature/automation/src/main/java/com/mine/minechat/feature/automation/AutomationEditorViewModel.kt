package com.mine.minechat.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.chatSelectable
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 编辑器加载态：Loading（既有任务在查库）/ Ready（task null = 新建）。
// 分态的意义：表单初值必须在任务快照到达之后初始化，否则首帧空表单会被 rememberSaveable 钉死。
sealed interface AutomationEditorState {
    data object Loading : AutomationEditorState
    data class Ready(val task: AutomationTask?) : AutomationEditorState
}

// 任务编辑器 VM（2026-11-09 v2 四轴全量）：加载既有任务（编辑态初值）+ 候选清单（范围/三件套选择器）
// + 保存。用户任务：执行类型 = 主线程/子代理二选一（记忆配方仅 SYSTEM）；范围三档；触发器集合多选；
// 三件套空 = 继承锚。
class AutomationEditorViewModel(
    private val repo: AutomationRepository,
    sessionRepo: SessionRepository,
    assistantRepo: AssistantRepository,
    modelRepo: ModelRepository,
    presetRepo: PresetRepository,
    toolCatalog: ToolCatalog,
) : ViewModel() {

    private val _state = MutableStateFlow<AutomationEditorState>(AutomationEditorState.Loading)
    val state: StateFlow<AutomationEditorState> = _state.asStateFlow()

    // ---- 候选清单（范围与三件套选择器）----

    // 全部主会话（「指定会话」锚选择器）
    val sessions: StateFlow<List<ChatSession>> = sessionRepo.observeMainSessions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 全部助手（「指定助手」锚选择器；系统代理不显）
    val assistants: StateFlow<List<Assistant>> = assistantRepo.assistants
        .map { list -> list.filterNot { it.id == SYSTEM_ASSISTANT_ID } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 聊天模型（三件套·模型选择器）
    val models: StateFlow<List<ModelInfo>> = modelRepo.models
        .map { it.chatSelectable() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 预设（三件套·预设选择器）
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 本地工具组（三件套·工具组勾选；快照——组集合稳定，MCP 刷新不影响组面）
    val toolGroups: List<String> = toolCatalog.all()
        .map { it.definition.group }
        .filter { it.isNotBlank() }
        .distinct()

    // taskId null = 新建：不必等库，直接 Ready(null)
    fun load(taskId: String?) {
        if (taskId == null) {
            _state.value = AutomationEditorState.Ready(null)
            return
        }
        viewModelScope.launch {
            _state.value = AutomationEditorState.Ready(repo.getById(taskId))
        }
    }

    // 保存（新建/编辑同口）：落库后回调（外壳弹回上一层——新建回列表、编辑回详情）
    fun save(
        existingId: String?,
        title: String,
        prompt: String,
        execution: ExecutionKind,
        anchorType: String,
        anchorId: String,
        triggers: List<AutomationTrigger>,
        modelId: String,
        presetId: String,
        toolGroups: List<String>,
        onSaved: () -> Unit,
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = existingId?.let { repo.getById(it) }
            if (existing == null) {
                repo.upsert(
                    AutomationTask(
                        id = "task-${UUID.randomUUID()}",
                        title = title,
                        prompt = prompt,
                        kind = AutomationKind.USER,
                        triggers = triggers,
                        anchorType = anchorType,
                        anchorId = anchorId,
                        execution = execution,
                        modelId = modelId,
                        presetId = presetId,
                        toolGroups = toolGroups,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            } else {
                // SYSTEM 任务：身份锁（标题/提示词/类型/范围不动），触发器与三件套可改（用户自己选触发条件）
                val locked = existing.kind == AutomationKind.SYSTEM
                repo.upsert(
                    existing.copy(
                        triggers = triggers,
                        modelId = modelId,
                        presetId = presetId,
                        toolGroups = toolGroups,
                        title = if (locked) existing.title else title,
                        prompt = if (locked) existing.prompt else prompt,
                        execution = if (locked) existing.execution else execution,
                        anchorType = if (locked) existing.anchorType else anchorType,
                        anchorId = if (locked) existing.anchorId else anchorId,
                        updatedAt = now,
                    ),
                )
            }
            onSaved()
        }
    }
}
