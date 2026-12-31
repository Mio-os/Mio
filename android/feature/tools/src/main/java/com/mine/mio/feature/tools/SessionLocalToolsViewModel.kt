package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import com.mine.mio.core.domain.tool.withToolGroup
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.domain.repository.HostFsRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.domain.tool.PermissionEnvironment
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.domain.workspace.WorkspaceInstructionNotice
import com.mine.mio.core.domain.workspace.WorkspaceSourcesInspector
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 会话工具开关与资源绑定共用三层配置入口（SessionConfigAccess）：
// 已建会话改独立快照；未落户新会话仅写本工作区稀疏草稿，绝不静默污染全局默认。
class SessionLocalToolsViewModel(
    private val owner: SessionConfigOwner,
    private val selection: ChatSelection,
    private val configs: SessionConfigAccess,
    knowledgeBaseRepo: KnowledgeBaseRepository,
    private val containerRepo: ContainerRepository,
    private val hostFsRepo: HostFsRepository = object : HostFsRepository {},
    modelRepo: ModelRepository,
    permissionEnvironments: PermissionEnvironmentSource,
    private val workspaceRebinder: WorkspaceRebinder? = null,
    private val workspaceSourcesInspector: WorkspaceSourcesInspector? = null,
    private val workspaceRepo: WorkspaceRepository? = null,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val boundNodeId: String = selection.activeNodeId.value

    private val serverStateFlow: StateFlow<ActiveServerState> =
        serverNodes?.activeState ?: MutableStateFlow(ActiveServerState())

    val showLinuxContainer: StateFlow<Boolean> = serverStateFlow
        .map { it.hasCapability(CAP_LINUX_CONTAINER) }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            serverStateFlow.value.hasCapability(CAP_LINUX_CONTAINER),
        )

    val config: StateFlow<SessionConfig?> = configs.observe(owner)
        .catch { e ->
            MineLog.w(TAG, "观察会话工具配置失败", e)
            emit(null)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    internal val workspaceEnvironment = (owner.sessionId?.let(permissionEnvironments::observe)
        ?: flowOf(PermissionEnvironment()))
        .catch { e ->
            MineLog.w(TAG, "观察工作区权限环境失败", e)
            emit(PermissionEnvironment())
        }

    // 知识库清单（绑定弹窗选项）
    val knowledgeBases: StateFlow<List<KnowledgeBase>> = knowledgeBaseRepo.knowledgeBases
        .catch { e ->
            MineLog.w(TAG, "观察知识库列表失败", e)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Linux 容器清单（绑定弹窗选项），惰性且仅在具备 linux_container 能力的节点订阅
    @OptIn(ExperimentalCoroutinesApi::class)
    val containers: StateFlow<List<Container>> by lazy {
        showLinuxContainer
            .flatMapLatest { show ->
                if (show) {
                    containerRepo.containers
                        .catch { e ->
                            MineLog.w(TAG, "观察容器列表失败", e)
                            emit(emptyList())
                        }
                } else {
                    flowOf(emptyList())
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    // 生图模型清单（绑定弹窗选项，只列 IMAGE 类型）
    val imageModels: StateFlow<List<ModelInfo>> = modelRepo.models
        .map { models -> models.filter { it.type == ModelType.IMAGE } }
        .catch { e ->
            MineLog.w(TAG, "观察生图模型列表失败", e)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _events = Channel<AppSnackbarNotice>(Channel.BUFFERED)
    val events: Flow<AppSnackbarNotice> = _events.receiveAsFlow()

    private val _showBindDialog = MutableStateFlow(false)
    val showBindDialog: StateFlow<Boolean> = _showBindDialog.asStateFlow()

    private val _showContainerBindDialog = MutableStateFlow(false)
    val showContainerBindDialog: StateFlow<Boolean> = _showContainerBindDialog.asStateFlow()

    init {
        viewModelScope.launch {
            serverStateFlow
                .map { it.hasCapability(CAP_LINUX_CONTAINER) }
                .distinctUntilChanged()
                .collect { hasLinuxContainer ->
                    if (!hasLinuxContainer) {
                        _showContainerBindDialog.value = false
                    }
                }
        }
    }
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
        if (selection.activeNodeId.value != boundNodeId) return
        val current = config.value ?: return
        val sid = owner.sessionId.orEmpty()
        viewModelScope.launch {
            try {
                val inspector = workspaceSourcesInspector ?: return@launch
                val snap = inspector.inspect(sid, current) ?: return@launch
                val sources = WorkspaceSources(snap.instructions, snap.skills, snap.notices)
                if (selection.activeNodeId.value == boundNodeId && config.value == current) {
                    _workspaceSources.value = sources
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "读取工作区来源失败: sid=$sid", e)
                if (selection.activeNodeId.value == boundNodeId) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "读取工作区来源失败"
                    _workspaceError.value = msg
                    _events.trySend(AppSnackbarNotice(msg, AppSnackbarType.Error))
                }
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
        val isRemoteHost: Boolean = false,
        val error: String? = null,
    )

    private val _directoryPicker = MutableStateFlow(DirectoryPickerState())
    val directoryPicker: StateFlow<DirectoryPickerState> = _directoryPicker.asStateFlow()
    private var directoryJob: Job? = null

    private val _workDirectoryRejected = MutableStateFlow(false)
    val workDirectoryRejected = _workDirectoryRejected.asStateFlow()

    fun openWorkDirectory() {
        if (selection.activeNodeId.value != boundNodeId) return
        _workDirectoryRejected.value = false
        directoryJob?.cancel()
        val remote = boundNodeId != com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            _directoryPicker.update { it.copy(loading = true, isRemoteHost = remote) }
            try {
                val current = config.value ?: configs.observe(owner).first()
                val wsId = current?.workspaceId?.takeIf { it.isNotBlank() }
                    ?: selection.currentWorkspaceId.value.takeIf { it.isNotBlank() }
                val workspacePath = wsId?.let { workspaceRepo?.getById(it)?.path }?.takeIf { it.isNotBlank() }
                val initialPath = workspacePath ?: current?.workspaceCwd.orEmpty()
                val roots = hostFsRepo.browseRoots("")
                val targetPath = initialPath.ifBlank { roots.defaultPath }
                val listing = hostFsRepo.listDirectories("", targetPath, includeFiles = true)
                if (directoryJob !== self) return@launch
                if (selection.activeNodeId.value != boundNodeId) {
                    _directoryPicker.update { it.copy(loading = false) }
                    return@launch
                }
                _directoryPicker.value = DirectoryPickerState(
                    loaded = true,
                    loading = false,
                    roots = roots,
                    listing = listing,
                    isRemoteHost = remote,
                    error = listing.error,
                )
            } catch (error: CancellationException) {
                if (directoryJob === self) {
                    _directoryPicker.update { it.copy(loading = false) }
                }
                throw error
            } catch (error: Exception) {
                MineLog.w(TAG, "打开工作目录失败", error)
                if (directoryJob === self) {
                    if (selection.activeNodeId.value == boundNodeId) {
                        _directoryPicker.update {
                            it.copy(
                                loaded = true,
                                loading = false,
                                error = error.message ?: "读取目录失败",
                            )
                        }
                    } else {
                        _directoryPicker.update { it.copy(loading = false) }
                    }
                }
            }
        }
        directoryJob = job
        job.start()
    }

    fun onBrowseDirectory(path: String) {
        if (selection.activeNodeId.value != boundNodeId) return
        directoryJob?.cancel()
        val remote = boundNodeId != com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            _directoryPicker.update { it.copy(loading = true, isRemoteHost = remote) }
            try {
                val listing = hostFsRepo.listDirectories("", path, includeFiles = true)
                if (directoryJob !== self) return@launch
                if (selection.activeNodeId.value != boundNodeId) {
                    _directoryPicker.update { it.copy(loading = false) }
                    return@launch
                }
                _directoryPicker.update {
                    it.copy(
                        loaded = true,
                        loading = false,
                        listing = listing,
                        error = listing.error,
                    )
                }
            } catch (error: CancellationException) {
                if (directoryJob === self) {
                    _directoryPicker.update { it.copy(loading = false) }
                }
                throw error
            } catch (error: Exception) {
                MineLog.w(TAG, "浏览目录失败: path=$path", error)
                if (directoryJob === self) {
                    if (selection.activeNodeId.value == boundNodeId) {
                        _directoryPicker.update {
                            it.copy(
                                loaded = true,
                                loading = false,
                                error = error.message ?: "读取目录失败",
                            )
                        }
                    } else {
                        _directoryPicker.update { it.copy(loading = false) }
                    }
                }
            }
        }
        directoryJob = job
        job.start()
    }

    fun onBrowseParent() {
        val parent = _directoryPicker.value.listing.parentPath ?: return
        onBrowseDirectory(parent)
    }

    fun onRefreshDirectoryPicker() {
        if (selection.activeNodeId.value != boundNodeId) return
        val activePath = _directoryPicker.value.listing.currentPath
        directoryJob?.cancel()
        val remote = boundNodeId != com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            _directoryPicker.update { it.copy(loading = true, isRemoteHost = remote) }
            try {
                val roots = hostFsRepo.browseRoots("")
                val targetPath = activePath.ifBlank { roots.defaultPath }
                val listing = hostFsRepo.listDirectories("", targetPath, includeFiles = true)
                if (directoryJob !== self) return@launch
                if (selection.activeNodeId.value != boundNodeId) {
                    _directoryPicker.update { it.copy(loading = false) }
                    return@launch
                }
                _directoryPicker.value = DirectoryPickerState(
                    loaded = true,
                    loading = false,
                    roots = roots,
                    listing = listing,
                    isRemoteHost = remote,
                    error = listing.error,
                )
            } catch (error: CancellationException) {
                if (directoryJob === self) {
                    _directoryPicker.update { it.copy(loading = false) }
                }
                throw error
            } catch (error: Exception) {
                MineLog.w(TAG, "刷新目录选择器失败: path=$activePath", error)
                if (directoryJob === self) {
                    if (selection.activeNodeId.value == boundNodeId) {
                        _directoryPicker.update {
                            it.copy(
                                loaded = true,
                                loading = false,
                                error = error.message ?: "刷新目录失败",
                            )
                        }
                    } else {
                        _directoryPicker.update { it.copy(loading = false) }
                    }
                }
            }
        }
        directoryJob = job
        job.start()
    }

    fun onCreateDirectory(name: String, onCreated: () -> Unit = {}) {
        if (selection.activeNodeId.value != boundNodeId) return
        val current = _directoryPicker.value
        val parentPath = current.listing.currentPath
        if (name.isBlank() || current.creating) return
        directoryJob?.cancel()
        _directoryPicker.update { it.copy(loading = false, creating = true, error = null) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                val created = hostFsRepo.createDirectory("", parentPath, name)
                if (selection.activeNodeId.value != boundNodeId) {
                    _directoryPicker.update { it.copy(creating = false) }
                    return@launch
                }
                if (created != null) {
                    val listing = hostFsRepo.listDirectories("", created, includeFiles = true)
                    if (directoryJob === self && selection.activeNodeId.value == boundNodeId) {
                        _directoryPicker.update {
                            it.copy(
                                loading = false,
                                creating = false,
                                listing = listing,
                                error = listing.error,
                            )
                        }
                        onCreated()
                    } else {
                        _directoryPicker.update { it.copy(creating = false) }
                    }
                } else {
                    _directoryPicker.update {
                        it.copy(
                            loading = false,
                            creating = false,
                            error = "新建文件夹失败",
                        )
                    }
                }
            } catch (error: CancellationException) {
                _directoryPicker.update { it.copy(creating = false) }
                throw error
            } catch (error: Exception) {
                MineLog.w(TAG, "新建目录失败: parent=$parentPath, name=$name", error)
                if (selection.activeNodeId.value == boundNodeId) {
                    _directoryPicker.update {
                        it.copy(
                            loading = false,
                            creating = false,
                            error = error.message ?: "新建文件夹失败",
                        )
                    }
                } else {
                    _directoryPicker.update { it.copy(creating = false) }
                }
            }
        }
        directoryJob = job
        job.start()
    }

    fun changeWorkDirectory(path: String, onChanged: () -> Unit = {}) {
        if (selection.activeNodeId.value != boundNodeId) return
        val current = config.value ?: return
        if (!_workspaceChanging.compareAndSet(false, true)) return
        val sid = owner.sessionId
        viewModelScope.launch {
            try {
                val changed = if (sid == null) {
                    val directory = if (path.isBlank()) {
                        ""
                    } else if (current.containerId.isBlank()) {
                        hostFsRepo.resolveDefaultDirectory(path)
                    } else {
                        containerRepo.resolveContainerDirectory(current.containerId, path)
                    }
                    if (selection.activeNodeId.value != boundNodeId) {
                        false
                    } else if (directory != null && config.value == current) {
                        configs.update(owner, expectedNodeId = boundNodeId) { it.copy(workspaceCwd = directory) }
                        true
                    } else {
                        false
                    }
                } else {
                    if (selection.activeNodeId.value != boundNodeId) false
                    else workspaceRebinder?.changeDirectory(sid, current.containerId, path) == true
                }
                if (selection.activeNodeId.value == boundNodeId) {
                    _workDirectoryRejected.value = !changed
                    if (changed) onChanged()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                MineLog.w(TAG, "切换工作目录失败: path=$path", error)
                if (selection.activeNodeId.value == boundNodeId) {
                    _workDirectoryRejected.value = true
                }
            } finally {
                _workspaceChanging.value = false
            }
        }
    }

    // 统一写入：已建会话写独立快照；未落户新会话仅写当前工作区稀疏草稿，绝不改写全局配置。
    private fun writeConfig(transform: (SessionConfig) -> SessionConfig) {
        if (selection.activeNodeId.value != boundNodeId) return
        viewModelScope.launch {
            try {
                configs.update(owner, expectedNodeId = boundNodeId, transform = transform)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "写入会话工具配置失败", e)
                if (selection.activeNodeId.value == boundNodeId) {
                    val detail = e.message?.trim().orEmpty()
                    val msg = if (detail.isNotEmpty()) "保存配置失败：$detail" else "保存会话工具配置失败，请重试"
                    _workspaceError.value = msg
                    _events.trySend(AppSnackbarNotice(msg, AppSnackbarType.Error))
                }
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

    fun onBindContainerClick() {
        if (!showLinuxContainer.value) return
        _showContainerBindDialog.value = true
    }

    fun onContainerBindDialogDismiss() {
        _showContainerBindDialog.value = false
    }

    internal fun onContainerClear() = onContainerSelect("", enabled = false)

    // 绑定/换绑/解绑 Linux 容器：仅改 containerId，绝不改变会话所属工作区目录（workspaceId / workspaceCwd）。
    fun onContainerSelect(containerId: String, enabled: Boolean = true) {
        _showContainerBindDialog.value = false
        writeConfig { it.copy(containerId = containerId) }
    }

    fun onAdvancedImageSelect(id: String) { writeConfig { it.copy(advancedImageProfileId = id) } }
    fun onVideoSelect(id: String) { writeConfig { it.copy(videoProfileId = id) } }

    fun onImageModelSelect(modelId: String) {
        writeConfig { it.copy(imageModelId = modelId) }
    }

    private companion object {
        const val TAG = "SessionLocalToolsViewModel"
        const val CAP_LINUX_CONTAINER = "linux_container"
    }
}
