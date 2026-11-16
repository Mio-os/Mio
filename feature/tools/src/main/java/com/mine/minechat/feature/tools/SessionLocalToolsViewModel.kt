package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import com.mine.minechat.core.domain.tool.withToolGroup
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.workspace.WorkspaceInstructionNotice
import com.mine.minechat.core.domain.workspace.WorkspacePrompt
import com.mine.minechat.core.domain.workspace.WorkspaceSource
import com.mine.minechat.core.domain.workspace.WorkspaceSkillSource
import com.mine.minechat.core.domain.workspace.WorkspaceRebinder
import com.mine.minechat.core.model.DEFAULT_WORKSPACE_CWD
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
import java.util.UUID

// 会话工具开关与资源绑定共用会话配置。
// 生效配置 = 会话快照优先，新聊天回退助手当前值。
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLocalToolsViewModel(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    knowledgeBaseRepo: KnowledgeBaseRepository,
    private val workEnvRepo: WorkEnvRepository,
    modelRepo: ModelRepository,
    private val workspaceRebinder: WorkspaceRebinder? = null,
    private val workspaceSource: WorkspaceSource? = null,
    private val workspaceSkills: WorkspaceSkillSource? = null,
    private val presets: PresetRepository? = null,
) : ViewModel() {

    // 当前会话快照（null = 新聊天未落库态）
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

    // 数据面（分区组件消费）：会话快照优先，新聊天回退助手当前值
    val config: StateFlow<SessionConfig?> = combine(sessionConfig, currentAssistant, selection.draftWorkspace) { config, assistant, draft ->
        config ?: assistant?.let {
            val defaults = PromptRouteResolver.effectiveConfig(null, it)
            if (draft == null) defaults else defaults.copy(
                workenvId = draft.workenvId,
                workspaceContext = draft.workspaceContext,
                workspaceBindingId = draft.workspaceBindingId,
                workspaceCwd = draft.workspaceCwd,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // 知识库清单（绑定弹窗选项）
    val knowledgeBases: StateFlow<List<KnowledgeBase>> = knowledgeBaseRepo.knowledgeBases
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 工作环境清单（绑定弹窗选项），惰性：首次读取才拉 WorkEnvEngine
    val workEnvs: StateFlow<List<WorkEnv>> by lazy {
        workEnvRepo.workEnvs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    // 生图模型清单（绑定弹窗选项，只列 IMAGE 类型）
    val imageModels: StateFlow<List<ModelInfo>> = modelRepo.models
        .map { models -> models.filter { it.type == ModelType.IMAGE } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _showBindDialog = MutableStateFlow(false)
    val showBindDialog: StateFlow<Boolean> = _showBindDialog.asStateFlow()

    private val _showWorkEnvBindDialog = MutableStateFlow(false)
    val showWorkEnvBindDialog: StateFlow<Boolean> = _showWorkEnvBindDialog.asStateFlow()
    private val _workspaceChanging = MutableStateFlow(false)
    val workspaceChanging = _workspaceChanging.asStateFlow()
    private val _workspaceError = MutableStateFlow<String?>(null)
    val workspaceError = _workspaceError.asStateFlow()
    private val _workspaceSources = MutableStateFlow<WorkspaceSources?>(null)
    val workspaceSources = _workspaceSources.asStateFlow()

    data class WorkspaceSources(
        val instructions: List<Pair<String, Boolean>>,
        val skills: List<String>,
        val notices: List<WorkspaceInstructionNotice>,
    )

    fun openWorkspaceSources() {
        val current = config.value ?: return
        val sid = selection.selectedSessionId.value.orEmpty()
        viewModelScope.launch {
            val run = workspaceSource?.open(sid, current) ?: return@launch
            val preset = presets?.getById(current.presetId)
                ?: presets?.getById(com.mine.minechat.core.model.BUILTIN_PRESET_ID)
            val families = preset?.let(WorkspacePrompt::instructionFamilies).orEmpty()
            val inspection = run.inspectRoot()
            val instructions = inspection.documents
                .groupBy { it.file.path }.map { (path, docs) -> path to docs.any { it.family in families } }
            val sources = WorkspaceSources(instructions, workspaceSkills?.list(run).orEmpty().map { it.id }, inspection.notices)
            if (selection.selectedSessionId.value.orEmpty() == sid && config.value == current) {
                _workspaceSources.value = sources
            }
        }
    }

    fun closeWorkspaceSources() {
        _workspaceSources.value = null
    }

    private val _showWorkDirectoryDialog = MutableStateFlow(false)
    val showWorkDirectoryDialog = _showWorkDirectoryDialog.asStateFlow()
    private val _workDirectoryRejected = MutableStateFlow(false)
    val workDirectoryRejected = _workDirectoryRejected.asStateFlow()

    fun openWorkDirectory() {
        _workDirectoryRejected.value = false
        _showWorkDirectoryDialog.value = true
    }

    fun closeWorkDirectory() {
        if (!_workspaceChanging.value) _showWorkDirectoryDialog.value = false
    }

    fun changeWorkDirectory(path: String) {
        val current = config.value ?: return
        if (current.workenvId.isBlank() || !_workspaceChanging.compareAndSet(false, true)) return
        val sid = selection.selectedSessionId.value
        viewModelScope.launch {
            try {
                val changed = if (sid.isNullOrBlank()) {
                    val directory = workEnvRepo.resolveWorkDirectory(current.workenvId, path)
                    directory != null && selection.selectedSessionId.value == sid && config.value == current &&
                        saveDraftDirectory(current, directory)
                } else {
                    workspaceRebinder?.changeDirectory(sid, current.workenvId, path) == true
                }
                _workDirectoryRejected.value = !changed
                if (changed) _showWorkDirectoryDialog.value = false
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                _workDirectoryRejected.value = true
            } finally {
                _workspaceChanging.value = false
            }
        }
    }

    private fun saveDraftDirectory(config: SessionConfig, directory: String): Boolean {
        selection.draftWorkspace.value = config.copy(workspaceCwd = directory)
        return true
    }

    private val _showImageModelBindDialog = MutableStateFlow(false)
    val showImageModelBindDialog: StateFlow<Boolean> = _showImageModelBindDialog.asStateFlow()

    // 分流写：已建会话改快照，新聊天态直写助手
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
        c.copy(localTools = c.localTools.withToolGroup(toolId, enabled))
    }

    fun onBindKnowledgeClick() {
        _showBindDialog.value = true
    }

    fun onBindDialogDismiss() {
        _showBindDialog.value = false
    }

    // 绑定/换绑/解绑（kbId "" = 解绑）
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

    fun onWorkEnvSelect(envId: String, enabled: Boolean = true) {
        if (!_workspaceChanging.compareAndSet(expect = false, update = true)) return
        val sid = selection.selectedSessionId.value
        val assistantId = selection.currentAssistantId.value
        viewModelScope.launch {
            try {
                _workspaceError.value = null
                if (sid.isNullOrBlank()) {
                    val assistant = assistantRepo.getById(assistantId) ?: return@launch
                    val previous = selection.draftWorkspace.value ?: SessionConfig.of(assistant)
                    selection.draftWorkspace.value = previous.copy(
                        workenvId = envId, workspaceContext = enabled && envId.isNotBlank(),
                        workspaceCwd = if (previous.workenvId == envId) previous.workspaceCwd else DEFAULT_WORKSPACE_CWD,
                        workspaceBindingId = UUID.randomUUID().toString(),
                    )
                } else if (workspaceRebinder != null) {
                    workspaceRebinder.bind(sid, envId, enabled)
                }
                _showWorkEnvBindDialog.value = false
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                _workspaceError.value = error.message
            } finally {
                _workspaceChanging.value = false
            }
        }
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
