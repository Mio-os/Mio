package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.WorkEnv
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 会话·本地工具页 VM（#54）：读写**当前会话 config 快照**，分流写——已建会话 = `updateConfig`
 * （快照上改，助手行不动 ⇒ 不回溯其他会话）；新聊天态（未落库）= 直写助手出厂值。
 * 生效配置 = 会话快照优先，哨兵回退助手当前值（`PromptRouteResolver.effectiveConfig` 口径）。
 * 候选三清单（知识库/工作环境/生图模型）与助手版共用同款流。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLocalToolsViewModel(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    knowledgeBaseRepo: KnowledgeBaseRepository,
    workEnvRepo: WorkEnvRepository,
    modelRepo: ModelRepository,
) : ViewModel() {

    /** 当前会话快照（null = 新聊天未落库态 ⇒ effectiveConfig 回退助手当前值）。 */
    private val sessionConfig: StateFlow<SessionConfig?> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null)
            else sessionRepo.observeById(sid).map { it?.config }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val currentAssistant: StateFlow<Assistant?> = combine(
        selection.currentAssistantId,
        assistantRepo.assistants,
    ) { id, list -> list.firstOrNull { it.id == id } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 数据面（分区组件消费）：会话快照优先，新聊天/哨兵回退助手当前值。 */
    val config: StateFlow<SessionConfig?> = combine(sessionConfig, currentAssistant) { config, assistant ->
        assistant?.let { PromptRouteResolver.effectiveConfig(config, it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 知识库清单（绑定弹窗选项）。 */
    val knowledgeBases: StateFlow<List<KnowledgeBase>> = knowledgeBaseRepo.knowledgeBases
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 工作环境清单（绑定弹窗选项）。**惰性**（P1-1）：首次读取（工具页打开）才拉 WorkEnvEngine，聊天页组合期不建。 */
    val workEnvs: StateFlow<List<WorkEnv>> by lazy {
        workEnvRepo.workEnvs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    /** 生图模型清单（绑定弹窗选项，只列 IMAGE 类型）。 */
    val imageModels: StateFlow<List<ModelInfo>> = modelRepo.models
        .map { models -> models.filter { it.type == ModelType.IMAGE } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _showBindDialog = MutableStateFlow(false)
    val showBindDialog: StateFlow<Boolean> = _showBindDialog.asStateFlow()

    private val _showWorkEnvBindDialog = MutableStateFlow(false)
    val showWorkEnvBindDialog: StateFlow<Boolean> = _showWorkEnvBindDialog.asStateFlow()

    private val _showImageModelBindDialog = MutableStateFlow(false)
    val showImageModelBindDialog: StateFlow<Boolean> = _showImageModelBindDialog.asStateFlow()

    /** 分流写：会话键改动经本口——已建会话改快照，新聊天态直写助手。 */
    private fun writeConfig(transform: (SessionConfig) -> SessionConfig) {
        val sid = selection.selectedSessionId.value
        if (sid.isNullOrBlank()) {
            viewModelScope.launch {
                val a = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
                // 新聊天态：把合成 config 的改动折回助手行（localTools/三软引用四键回写）
                val updated = transform(SessionConfig.of(a))
                assistantRepo.upsert(
                    a.copy(
                        localTools = updated.localTools,
                        knowledgeBaseId = updated.knowledgeBaseId,
                        workenvId = updated.workenvId,
                        imageModelId = updated.imageModelId,
                    ),
                )
            }
        } else {
            viewModelScope.launch {
                sessionRepo.updateConfig(sid) { c -> transform(c ?: SessionConfig()) }
            }
        }
    }

    fun onToggleTool(toolId: String, enabled: Boolean) = writeConfig { c ->
        val newList = if (enabled) c.localTools + toolId else c.localTools - toolId
        c.copy(localTools = newList.distinct())
    }

    fun onBindKnowledgeClick() {
        _showBindDialog.value = true
    }

    fun onBindDialogDismiss() {
        _showBindDialog.value = false
    }

    /** 绑定/换绑/解绑（[kbId] "" = 解绑）：死引用读时过滤，工具查不到即报未绑定。 */
    fun onKnowledgeBaseSelect(kbId: String) {
        _showBindDialog.value = false
        writeConfig { it.copy(knowledgeBaseId = kbId) }
    }

    fun onBindWorkEnvClick() {
        _showWorkEnvBindDialog.value = true
    }

    fun onWorkEnvBindDialogDismiss() {
        _showWorkEnvBindDialog.value = false
    }

    fun onWorkEnvSelect(envId: String) {
        _showWorkEnvBindDialog.value = false
        writeConfig { it.copy(workenvId = envId) }
    }

    fun onBindImageModelClick() {
        _showImageModelBindDialog.value = true
    }

    fun onImageModelBindDialogDismiss() {
        _showImageModelBindDialog.value = false
    }

    fun onImageModelSelect(modelId: String) {
        _showImageModelBindDialog.value = false
        writeConfig { it.copy(imageModelId = modelId) }
    }
}
