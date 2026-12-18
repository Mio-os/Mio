package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import com.mine.mio.core.domain.tool.withToolGroup
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.domain.workspace.WorkspaceInstructionNotice
import com.mine.mio.core.domain.workspace.WorkspacePrompt
import com.mine.mio.core.domain.workspace.WorkspaceSource
import com.mine.mio.core.domain.workspace.WorkspaceSkillSource
import com.mine.mio.core.domain.workspace.WorkspaceSourcesInspector
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.WorkEnv
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 会话工具开关与资源绑定共用三层配置入口（SessionConfigAccess）：
// 已建会话改独立快照；未落户新会话仅写本工作区稀疏草稿，绝不静默污染全局默认。
class SessionLocalToolsViewModel(
    private val owner: SessionConfigOwner,
    private val selection: ChatSelection,
    private val configs: SessionConfigAccess,
    knowledgeBaseRepo: KnowledgeBaseRepository,
    private val workEnvRepo: WorkEnvRepository,
    modelRepo: ModelRepository,
    permissionEnvironments: PermissionEnvironmentSource,
    private val workspaceRebinder: WorkspaceRebinder? = null,
    private val workspaceSource: WorkspaceSource? = null,
    private val workspaceSkills: WorkspaceSkillSource? = null,
    private val presets: PresetRepository? = null,
    private val workspaceSourcesInspector: WorkspaceSourcesInspector? = null,
    private val workspaceRepo: WorkspaceRepository? = null,
) : ViewModel() {

    val config: StateFlow<SessionConfig?> = configs.observe(owner)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    internal val workspaceEnvironment = owner.sessionId?.let(permissionEnvironments::observe)
        ?: flowOf(PermissionEnvironment())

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
        val sid = owner.sessionId.orEmpty()
        viewModelScope.launch {
            val sources = if (workspaceSourcesInspector != null) {
                val snap = workspaceSourcesInspector.inspect(sid, current) ?: return@launch
                WorkspaceSources(snap.instructions, snap.skills, snap.notices)
            } else {
                val run = workspaceSource?.open(sid, current) ?: return@launch
                val preset = current.presetId.takeIf { it.isNotBlank() }?.let { presets?.getById(it) }
                val families = preset?.let(WorkspacePrompt::instructionFamilies).orEmpty()
                val inspection = run.inspectRoot()
                val instructions = inspection.documents
                    .groupBy { it.file.path }.map { (path, docs) -> path to docs.any { it.family in families } }
                WorkspaceSources(instructions, workspaceSkills?.list(run).orEmpty().map { it.id }, inspection.notices)
            }
            if (config.value == current) {
                _workspaceSources.value = sources
            }
        }
    }

    fun closeWorkspaceSources() {
        _workspaceSources.value = null
    }

    data class DirectoryPickerState(
        val loaded: Boolean = false,
        val loading: Boolean = false,
        val roots: HostDirectoryRoots = HostDirectoryRoots(),
        val listing: HostDirectoryListing = HostDirectoryListing(currentPath = ""),
        val creating: Boolean = false,
        val error: String? = null,
    )

    private val _directoryPicker = MutableStateFlow(DirectoryPickerState())
    val directoryPicker: StateFlow<DirectoryPickerState> = _directoryPicker.asStateFlow()
    private var directoryJob: kotlinx.coroutines.Job? = null

    private val _workDirectoryRejected = MutableStateFlow(false)
    val workDirectoryRejected = _workDirectoryRejected.asStateFlow()

    fun openWorkDirectory() {
        _workDirectoryRejected.value = false
        directoryJob?.cancel()
        directoryJob = viewModelScope.launch {
            _directoryPicker.value = _directoryPicker.value.copy(loading = true)
            try {
                val current = config.value ?: configs.observe(owner).first()
                val wsId = current?.workspaceId?.takeIf { it.isNotBlank() }
                    ?: selection.currentWorkspaceId.value.takeIf { it.isNotBlank() }
                val workspacePath = wsId?.let { workspaceRepo?.getById(it)?.path }?.takeIf { it.isNotBlank() }
                val initialPath = workspacePath ?: current?.workspaceCwd.orEmpty()
                val roots = workEnvRepo.browseRoots("")
                val targetPath = initialPath.ifBlank { roots.defaultPath }
                val listing = workEnvRepo.listDirectories("", targetPath, includeFiles = true)
                _directoryPicker.value = DirectoryPickerState(
                    loaded = true,
                    loading = false,
                    roots = roots,
                    listing = listing,
                    error = listing.error,
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                _directoryPicker.value = _directoryPicker.value.copy(
                    loaded = true,
                    loading = false,
                    error = error.message ?: "读取目录失败",
                )
            }
        }
    }

    fun onBrowseDirectory(path: String) {
        directoryJob?.cancel()
        directoryJob = viewModelScope.launch {
            _directoryPicker.value = _directoryPicker.value.copy(loading = true)
            try {
                val listing = workEnvRepo.listDirectories("", path, includeFiles = true)
                _directoryPicker.value = _directoryPicker.value.copy(
                    loaded = true,
                    loading = false,
                    listing = listing,
                    error = listing.error,
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                _directoryPicker.value = _directoryPicker.value.copy(
                    loaded = true,
                    loading = false,
                    error = error.message ?: "读取目录失败",
                )
            }
        }
    }

    fun onBrowseParent() {
        val parent = _directoryPicker.value.listing.parentPath ?: return
        onBrowseDirectory(parent)
    }

    fun onRefreshDirectoryPicker() {
        val activePath = _directoryPicker.value.listing.currentPath
        directoryJob?.cancel()
        directoryJob = viewModelScope.launch {
            _directoryPicker.value = _directoryPicker.value.copy(loading = true)
            try {
                val roots = workEnvRepo.browseRoots("")
                val targetPath = activePath.ifBlank { roots.defaultPath }
                val listing = workEnvRepo.listDirectories("", targetPath, includeFiles = true)
                _directoryPicker.value = DirectoryPickerState(
                    loaded = true,
                    loading = false,
                    roots = roots,
                    listing = listing,
                    error = listing.error,
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                _directoryPicker.value = _directoryPicker.value.copy(
                    loaded = true,
                    loading = false,
                    error = error.message ?: "刷新目录失败",
                )
            }
        }
    }

    fun onCreateDirectory(name: String, onCreated: () -> Unit = {}) {
        val parentPath = _directoryPicker.value.listing.currentPath
        if (name.isBlank() || _directoryPicker.value.creating) return
        viewModelScope.launch {
            _directoryPicker.value = _directoryPicker.value.copy(creating = true)
            try {
                val created = workEnvRepo.createDirectory("", parentPath, name)
                if (created != null) {
                    val listing = workEnvRepo.listDirectories("", created, includeFiles = true)
                    _directoryPicker.value = _directoryPicker.value.copy(
                        creating = false,
                        listing = listing,
                        error = listing.error,
                    )
                    onCreated()
                } else {
                    _directoryPicker.value = _directoryPicker.value.copy(
                        creating = false,
                        error = "新建文件夹失败",
                    )
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                _directoryPicker.value = _directoryPicker.value.copy(
                    creating = false,
                    error = error.message ?: "新建文件夹失败",
                )
            }
        }
    }

    fun changeWorkDirectory(path: String, onChanged: () -> Unit = {}) {
        val current = config.value ?: return
        if (!_workspaceChanging.compareAndSet(false, true)) return
        val sid = owner.sessionId
        viewModelScope.launch {
            try {
                val changed = if (sid == null) {
                    val directory = if (path.isBlank()) {
                        ""
                    } else {
                        workEnvRepo.resolveWorkDirectory(current.workenvId, path)
                    }
                    if (directory != null && config.value == current) {
                        configs.update(owner) { it.copy(workspaceCwd = directory) }
                        true
                    } else {
                        false
                    }
                } else {
                    workspaceRebinder?.changeDirectory(sid, current.workenvId, path) == true
                }
                _workDirectoryRejected.value = !changed
                if (changed) onChanged()
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                _workDirectoryRejected.value = true
            } finally {
                _workspaceChanging.value = false
            }
        }
    }

    // 统一写入：已建会话写独立快照；未落户新会话仅写当前工作区稀疏草稿，绝不改写全局配置。
    private fun writeConfig(transform: (SessionConfig) -> SessionConfig) {
        viewModelScope.launch {
            try {
                configs.update(owner, transform)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                com.mine.mio.core.model.log.MineLog.w("SessionLocalToolsViewModel", "写入会话工具配置失败", e)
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

    internal fun onWorkEnvClear() = onWorkEnvSelect("", enabled = false)

    // 绑定/换绑/解绑工作环境（容器工具链）：仅改 workenvId，绝不改变会话所属工作区目录（workspaceId / workspaceCwd）。
    fun onWorkEnvSelect(envId: String, enabled: Boolean = true) {
        _showWorkEnvBindDialog.value = false
        writeConfig { it.copy(workenvId = envId) }
    }

    fun onAdvancedImageSelect(id: String) { writeConfig { it.copy(advancedImageProfileId = id) } }
    fun onVideoSelect(id: String) { writeConfig { it.copy(videoProfileId = id) } }

    fun onImageModelSelect(modelId: String) {
        writeConfig { it.copy(imageModelId = modelId) }
    }
}
