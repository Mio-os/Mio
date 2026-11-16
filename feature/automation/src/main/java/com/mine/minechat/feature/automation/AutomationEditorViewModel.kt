package com.mine.minechat.feature.automation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.AutomationPosition
import com.mine.minechat.core.model.isSupportedSetup
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ChatSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import com.mine.minechat.core.model.AutomationTrigger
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
    data object Missing : AutomationEditorState
    data class Ready(val task: AutomationTask?) : AutomationEditorState
}

// 任务编辑器 VM（2026-11-10 收口四参）：加载既有任务（编辑态初值）+ 候选清单（助手/模型/预设）
// + 保存。新建 = 两型（主线程/子代理）× 范围两档（指定助手/全部）× 触发器 × 模型/预设；
// 既有任务只改标题与提示词，其余原样带回。
class AutomationEditorViewModel(
    private val repo: AutomationRepository,
    assistantRepo: AssistantRepository,
    modelRepo: ModelRepository,
    private val presetRepo: PresetRepository,
    private val sessions: SessionRepository,
) : ViewModel() {

    private var draftInitialized = false
    internal var draft by mutableStateOf(AutomationTask("", "", "", anchorType = "GLOBAL", anchorId = ""))
    internal var draftName by mutableStateOf("")
    internal var draftExecutionSelected by mutableStateOf(false)
    internal var draftTriggers by mutableStateOf(formStateOf(emptyList()))

    internal fun initializeDraft(existing: AutomationTask?, anchorSessionId: String?) {
        if (draftInitialized) return
        draftInitialized = true
        draft = existing?.let { if (it.presetBindingRequired) it.copy(presetId = "") else it }
            ?: AutomationTask(
                id = "", title = "", prompt = "",
                anchorType = if (anchorSessionId == null) "" else "SESSION",
                anchorId = anchorSessionId.orEmpty(),
            )
        draftName = existing?.title.orEmpty()
        draftExecutionSelected = existing != null
        draftTriggers = formStateOf(draft.triggers)
    }

    internal fun toggleDraftTool(group: String, enabled: Boolean) {
        draft = draft.copy(toolGroups = if (enabled) (draft.toolGroups + group).distinct() else draft.toolGroups - group)
    }

    private val _state = MutableStateFlow<AutomationEditorState>(AutomationEditorState.Loading)
    val state: StateFlow<AutomationEditorState> = _state.asStateFlow()

    // 首帧兜底：详情页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场以库真值接管。
    fun seed(task: AutomationTask) {
        if (_state.value != AutomationEditorState.Loading) return
        _state.value = AutomationEditorState.Ready(task)
    }

    // ---- 候选清单（范围与配置选择器）----

    // 全部助手（「指定助手」锚选择器；系统代理不显）
    val assistants: StateFlow<List<Assistant>> = assistantRepo.assistants
        .map { list -> list.filterNot { it.id == SYSTEM_ASSISTANT_ID } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 聊天模型（三件套·模型选择器）
    val models: StateFlow<List<ModelInfo>> = modelRepo.models
        .map { it.chatSelectable() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val imageModels = modelRepo.models.map { models -> models.filter { it.type == ModelType.IMAGE } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 预设（三件套·预设选择器）
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val mainSessions = sessions.observeMainSessions().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // taskId null = 新建：不必等库，直接 Ready(null)
    fun observeSession(id: String?): Flow<ChatSession?> = id?.let(sessions::observeById) ?: flowOf(null)

    fun load(taskId: String?) {
        if (taskId == null) {
            _state.value = AutomationEditorState.Ready(null)
            return
        }
        viewModelScope.launch {
            _state.value = repo.getById(taskId)?.let { AutomationEditorState.Ready(it) } ?: AutomationEditorState.Missing
        }
    }

    internal fun saveDraft(
        existingId: String?,
        anchorSessionId: String?,
        onError: (Int?) -> Unit,
        onSaved: () -> Unit,
    ) {
        val built = buildTriggers(draftTriggers)
        val task = draft.copy(triggers = built.triggers)
        val error = when {
            draftName.isBlank() -> R.string.automation_field_required
            !draftExecutionSelected -> R.string.automation_error_no_execution
            built.invalid -> R.string.automation_field_invalid
            task.triggers.isEmpty() -> R.string.automation_error_no_trigger
            !task.isSupportedSetup() -> R.string.automation_execution_incompatible
            task.anchorType != "GLOBAL" && task.anchorId.isBlank() -> R.string.automation_error_anchor
            else -> null
        }
        onError(error)
        if (error != null) return
        save(
            existingId = existingId,
            title = draftName.trim(),
            execution = task.execution,
            anchorType = task.anchorType,
            anchorId = task.anchorId,
            triggers = task.triggers,
            modelId = task.modelId,
            presetId = task.presetId,
            toolGroups = task.toolGroups,
            position = task.position,
            returnResult = task.returnResult,
            enabled = task.enabled,
            anchorSessionId = anchorSessionId,
            onInvalid = { onError(R.string.automation_preset_required) },
            onMissingTarget = { onError(R.string.automation_task_missing) },
            onSaved = onSaved,
        )
    }

    // 保存（新建/编辑同口）：落库后回调（外壳弹回上一层——新建回列表、编辑回详情）
    fun save(
        existingId: String?,
        title: String,
        execution: ExecutionKind,
        anchorType: String,
        anchorId: String,
        triggers: List<AutomationTrigger>,
        modelId: String,
        presetId: String,
        toolGroups: List<String>,
        onSaved: () -> Unit,
        anchorSessionId: String? = null,
        onMissingTarget: () -> Unit = {},
        position: AutomationPosition = AutomationPosition.AFTER_REPLY,
        returnResult: Boolean = false,
        enabled: Boolean = true,
        onInvalid: () -> Unit = {},
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = existingId?.let { repo.getById(it) }
            if ((existingId != null && existing == null) ||
                ((anchorSessionId ?: anchorId.takeIf { anchorType == "SESSION" })?.let { sessions.getById(it) == null } == true)
            ) {
                onMissingTarget()
                return@launch
            }
            val config = AutomationTask("", title, "", anchorType = if (anchorSessionId != null) "SESSION" else anchorType,
                anchorId = anchorId, execution = execution, triggers = triggers, presetId = presetId,
                position = position, returnResult = returnResult)
            if (presetRepo.getById(presetId) == null || !config.isSupportedSetup()) {
                onInvalid()
                return@launch
            }
            if (existing == null) {
                repo.upsert(
                    AutomationTask(
                        id = "task-${UUID.randomUUID()}",
                        title = title,
                        prompt = "",
                        kind = AutomationKind.USER,
                        position = position,
                        returnResult = returnResult,
                        enabled = enabled,
                        triggers = triggers,
                        anchorType = if (anchorSessionId == null) anchorType else "SESSION",
                        anchorId = anchorSessionId ?: anchorId,
                        execution = execution,
                        modelId = modelId,
                        presetId = presetId,
                        toolGroups = toolGroups,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            } else {
                repo.upsert(
                    existing.copy(
                        triggers = triggers,
                        modelId = modelId,
                        presetId = presetId,
                        toolGroups = toolGroups,
                        title = title,
                        execution = execution,
                        position = position,
                        returnResult = returnResult,
                        enabled = enabled,
                        presetBindingRequired = false,
                        anchorType = if (existing.anchorType == "SESSION") existing.anchorType else anchorType,
                        anchorId = if (existing.anchorType == "SESSION") existing.anchorId else anchorId,
                        nextFireAt = existing.nextFireAt.takeIf { triggers == existing.triggers },
                        updatedAt = now,
                    ),
                )
            }
            onSaved()
        }
    }
}
