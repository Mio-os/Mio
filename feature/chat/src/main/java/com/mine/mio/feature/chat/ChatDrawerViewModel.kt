package com.mine.mio.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.repository.WorkspaceRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DaylightSchedule
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.Workspace
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// 侧边栏新建工作区弹层状态（命名 + 宿主机真实目录浏览）。
data class DrawerCreateWorkspaceState(
    val visible: Boolean = false,
    val name: String = "",
    val selectedPath: String = "",
    val roots: HostDirectoryRoots = HostDirectoryRoots(),
    val listing: HostDirectoryListing = HostDirectoryListing(currentPath = ""),
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val creatingDir: Boolean = false,
    val creating: Boolean = false,
    val isRemoteHost: Boolean = false,
    val error: String? = null,
) {
    val canConfirm: Boolean get() = name.isNotBlank() && selectedPath.isNotBlank() && !creating
}

// 侧边栏状态（逻辑三层：全局 → 工作区 → 会话）：
// 顶部工作区切换器 + 新建工作区（纯真实工作区，无虚拟日常分组）；列表仅展示当前工作区的会话。
class ChatDrawerViewModel internal constructor(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val workspaceRepo: WorkspaceRepository,
    private val workEnvRepo: WorkEnvRepository,
    private val assistantRepo: AssistantRepository,
    private val memoryRepo: MemoryRepository,
    private val viewState: ChatViewStateStore,
    private val sessionDeletion: SessionDeletionPort,
    private val daylightRepo: DaylightRepository,
    private val configRepo: ConfigRepository? = null,
) : ViewModel() {

    val daylight: StateFlow<DaylightSchedule> = daylightRepo.schedule

    private val _createWorkspace = MutableStateFlow(DrawerCreateWorkspaceState())
    val createWorkspace: StateFlow<DrawerCreateWorkspaceState> = _createWorkspace.asStateFlow()

    val workspaces: StateFlow<List<DrawerWorkspaceOption>> = combine(
        sessionRepo.observeMainSessions()
            .onStart { emit(emptyList()) }
            .catch { e ->
                MineLog.w("ChatDrawerViewModel", "工作区计数收集会话流失败", e)
                emit(emptyList())
            },
        workspaceRepo.workspaces
            .catch { e ->
                MineLog.w("ChatDrawerViewModel", "收集工作区列表失败", e)
                emit(emptyList())
            },
    ) { sessions, list ->
        buildWorkspaceOptions(sessions, list)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeWorkspace: StateFlow<DrawerWorkspaceOption?> = combine(
        workspaces,
        selection.currentWorkspaceId,
    ) { options, activeId ->
        options.firstOrNull { it.id == activeId } ?: options.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val items: StateFlow<List<SessionListItem>> = combine(
        sessionRepo.observeMainSessions()
            .catch { e ->
                MineLog.w("ChatDrawerViewModel", "收集主会话列表失败", e)
                emit(emptyList())
            },
        workspaceRepo.workspaces
            .onStart { emit(emptyList()) }
            .catch { e ->
                MineLog.w("ChatDrawerViewModel", "会话过滤收集工作区流失败", e)
                emit(emptyList())
            },
        assistantRepo.assistants
            .onStart { emit(emptyList()) }
            .catch { e ->
                MineLog.w("ChatDrawerViewModel", "会话过滤收集助手流失败", e)
                emit(emptyList())
            },
        selection.currentWorkspaceId,
    ) { sessions, list, assistants, workspaceId ->
        filterSessionsForWorkspace(sessions, list, assistants, workspaceId)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var activeNodeId: String = selection.activeNodeId.value

    var drawerScrollIndex: Int = viewState.readDrawerIndex(activeNodeId)
        private set
    var drawerScrollOffset: Int = viewState.readDrawerOffset(activeNodeId)
        private set

    private var flushJob: Job? = null
    private var workspaceSwitchJob: Job? = null
    private var browseJob: Job? = null
    @Volatile
    private var deletingWorkspaceId: String? = null

    private suspend fun readSessionsLogged(context: String): List<ChatSession> = try {
        sessionRepo.observeMainSessions().first()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w("ChatDrawerViewModel", "$context 读取会话列表失败", e)
        emptyList()
    }

    private suspend fun readWorkspacesLogged(context: String): List<Workspace> = try {
        workspaceRepo.workspaces.first()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w("ChatDrawerViewModel", "$context 读取工作区列表失败", e)
        emptyList()
    }

    init {
        viewModelScope.launch {
            selection.activeNodeId.collect { nextNodeId ->
                if (nextNodeId == activeNodeId) return@collect
                flushJob?.cancel()
                workspaceSwitchJob?.cancel()
                browseJob?.cancel()
                _createWorkspace.value = DrawerCreateWorkspaceState()
                viewState.writeDrawer(drawerScrollIndex, drawerScrollOffset, activeNodeId)
                activeNodeId = nextNodeId
                drawerScrollIndex = viewState.readDrawerIndex(nextNodeId)
                drawerScrollOffset = viewState.readDrawerOffset(nextNodeId)
            }
        }
        // 确保当前选中的工作区始终指向有效真实工作区：冷启优先恢复本节点持久化工作区，
        // 若当前工作区已失效（如远端被删），原子切至首个有效工作区并同步落定该工作区下的会话（避免左右脑分裂）。
        viewModelScope.launch {
            workspaceRepo.workspaces
                .catch { e ->
                    MineLog.w("ChatDrawerViewModel", "工作区回落监听失败", e)
                }
                .collect { list ->
                    if (list.isEmpty()) return@collect
                    val nodeAtStart = selection.activeNodeId.value
                    val current = selection.currentWorkspaceId.value
                    if (list.any { it.id == current }) return@collect
                    // 本地 deleteWorkspace 正在接管回落，避免与列表流发生双切竞态
                    if (deletingWorkspaceId == current) return@collect
                    val saved = viewState.readLastWorkspaceId(nodeAtStart)
                    val targetWsId = list.firstOrNull { it.id == saved }?.id ?: list.first().id
                    viewState.writeLastWorkspaceId(targetWsId, nodeAtStart)
                    if (current.isBlank()) {
                        // 首次冷启：若已有恢复会话则保留（后续由 syncSessionModelAndGreeting 对齐），仅落位工作区指针
                        selection.selectWorkspace(targetWsId)
                    } else {
                        val sessions = readSessionsLogged("失效工作区自动回落")
                        if (selection.activeNodeId.value != nodeAtStart) return@collect
                        val nextSession = pickLatestSessionForWorkspace(sessions, list, targetWsId)
                        selection.switchWorkspace(targetWsId, nextSession?.id, nextSession?.assistantId.orEmpty())
                    }
                }
        }
    }

    fun selectWorkspace(workspaceId: String) {
        val target = workspaceId.trim()
        if (target.isEmpty() || target == selection.currentWorkspaceId.value) return
        val nodeAtStart = selection.activeNodeId.value
        viewState.writeLastWorkspaceId(target, nodeAtStart)
        workspaceSwitchJob?.cancel()
        workspaceSwitchJob = viewModelScope.launch {
            val allWorkspaces = readWorkspacesLogged("切换工作区($target)")
            val allSessions = readSessionsLogged("切换工作区($target)")
            if (selection.activeNodeId.value != nodeAtStart) return@launch
            val nextSession = pickLatestSessionForWorkspace(allSessions, allWorkspaces, target)
            selection.switchWorkspace(target, nextSession?.id, nextSession?.assistantId.orEmpty())
        }
    }

    fun renameWorkspace(workspaceId: String, name: String) {
        val clean = name.trim()
        if (workspaceId.isBlank() || clean.isEmpty()) return
        val nodeAtStart = selection.activeNodeId.value
        viewModelScope.launch {
            if (selection.activeNodeId.value != nodeAtStart) return@launch
            try {
                workspaceRepo.rename(workspaceId, clean)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w("ChatDrawerViewModel", "重命名工作区失败: $workspaceId", e)
            }
        }
    }

    fun updateWorkspaceAvatar(workspaceId: String, avatar: String) {
        if (workspaceId.isBlank()) return
        val nodeAtStart = selection.activeNodeId.value
        viewModelScope.launch {
            if (selection.activeNodeId.value != nodeAtStart) return@launch
            try {
                workspaceRepo.updateAvatar(workspaceId, avatar.trim())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w("ChatDrawerViewModel", "更新工作区头像失败: $workspaceId", e)
            }
        }
    }

    fun deleteWorkspace(workspaceId: String) {
        val target = workspaceId.trim()
        if (target.isEmpty() || deletingWorkspaceId == target) return
        val nodeAtStart = selection.activeNodeId.value
        val wasActive = selection.currentWorkspaceId.value == target
        deletingWorkspaceId = target
        viewModelScope.launch {
            try {
                try {
                    workspaceRepo.delete(target)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w("ChatDrawerViewModel", "删除工作区失败: $target", e)
                    return@launch
                }
                if (selection.activeNodeId.value != nodeAtStart) return@launch
                selection.clearDraft(target, nodeAtStart)
                try {
                    configRepo?.deleteWorkspaceConfig(target)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w("ChatDrawerViewModel", "清理工作区默认配置失败: $target", e)
                }
                try {
                    memoryRepo.deleteScopeFiles(MemoryScope.workspace(target))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w("ChatDrawerViewModel", "清理工作区记忆文件失败: $target", e)
                }
                if (wasActive && selection.activeNodeId.value == nodeAtStart) {
                    workspaceSwitchJob?.cancel()
                    val remaining = readWorkspacesLogged("删除工作区回落($target)")
                        .filter { it.id != target }
                    if (selection.activeNodeId.value != nodeAtStart) return@launch
                    val nextWs = remaining.firstOrNull()?.id.orEmpty()
                    viewState.writeLastWorkspaceId(nextWs, nodeAtStart)
                    if (nextWs.isNotEmpty()) {
                        val allSessions = readSessionsLogged("删除工作区回落($target)")
                        if (selection.activeNodeId.value != nodeAtStart) return@launch
                        val nextSession = pickLatestSessionForWorkspace(allSessions, remaining, nextWs)
                        selection.switchWorkspace(nextWs, nextSession?.id, nextSession?.assistantId.orEmpty())
                    } else {
                        selection.switchWorkspace("", sessionId = null, assistantId = "")
                    }
                }
            } finally {
                if (deletingWorkspaceId == target) deletingWorkspaceId = null
            }
        }
    }

    // ---- 侧边栏「+」新建工作区（命名 + 真实目录浏览 → 创建并立即切换至空白新会话）----

    fun openCreateWorkspace() {
        browseJob?.cancel()
        val nodeAtStart = selection.activeNodeId.value
        val remote = nodeAtStart != com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
        _createWorkspace.value = DrawerCreateWorkspaceState(
            visible = true,
            loading = true,
            isRemoteHost = remote,
        )
        browseJob = viewModelScope.launch {
            val roots = runCatching { workEnvRepo.browseRoots("") }
                .onFailure { if (it is CancellationException) throw it else MineLog.w("ChatDrawerViewModel", "读取宿主机根目录失败", it) }
                .getOrDefault(HostDirectoryRoots())
            val startPath = roots.defaultPath
            val listing = runCatching { workEnvRepo.listDirectories("", startPath) }
                .onFailure { if (it is CancellationException) throw it else MineLog.w("ChatDrawerViewModel", "读取初始目录失败: $startPath", it) }
                .getOrDefault(HostDirectoryListing(currentPath = startPath, error = "读取目录失败"))
            if (selection.activeNodeId.value != nodeAtStart) return@launch
            val resolved = listing.currentPath.ifBlank { startPath }
            _createWorkspace.update {
                it.copy(
                    roots = roots,
                    listing = listing,
                    selectedPath = resolved,
                    loaded = true,
                    loading = false,
                    error = listing.error,
                )
            }
        }
    }

    fun onCreateWorkspaceNameChange(name: String) {
        _createWorkspace.update { it.copy(name = name, error = null) }
    }

    fun onBrowseCreateDirectory(path: String) {
        browseJob?.cancel()
        val nodeAtStart = selection.activeNodeId.value
        _createWorkspace.update { it.copy(loading = true, error = null) }
        browseJob = viewModelScope.launch {
            val listing = runCatching { workEnvRepo.listDirectories("", path) }
                .onFailure { if (it is CancellationException) throw it else MineLog.w("ChatDrawerViewModel", "浏览目录失败: $path", it) }
                .getOrDefault(HostDirectoryListing(currentPath = path, error = "读取目录失败"))
            if (selection.activeNodeId.value != nodeAtStart) return@launch
            val resolved = listing.currentPath.ifBlank { path }
            _createWorkspace.update { current ->
                val suggested = if (current.name.isBlank() && resolved.isNotBlank()) {
                    resolved.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
                } else {
                    current.name
                }
                current.copy(
                    name = suggested,
                    selectedPath = resolved,
                    listing = listing,
                    loaded = true,
                    loading = false,
                    error = listing.error,
                )
            }
        }
    }

    fun onRefreshCreateDirectory() {
        browseJob?.cancel()
        val nodeAtStart = selection.activeNodeId.value
        val activePath = _createWorkspace.value.listing.currentPath.ifBlank { _createWorkspace.value.selectedPath }
        _createWorkspace.update { it.copy(loading = true, error = null) }
        browseJob = viewModelScope.launch {
            val roots = runCatching { workEnvRepo.browseRoots("") }
                .onFailure { if (it is CancellationException) throw it else MineLog.w("ChatDrawerViewModel", "刷新宿主机根目录失败", it) }
                .getOrDefault(_createWorkspace.value.roots)
            val targetPath = activePath.ifBlank { roots.defaultPath }
            val listing = runCatching { workEnvRepo.listDirectories("", targetPath) }
                .onFailure { if (it is CancellationException) throw it else MineLog.w("ChatDrawerViewModel", "刷新目录失败: $targetPath", it) }
                .getOrDefault(HostDirectoryListing(currentPath = targetPath, error = "刷新目录失败"))
            if (selection.activeNodeId.value != nodeAtStart) return@launch
            val resolved = listing.currentPath.ifBlank { targetPath }
            _createWorkspace.update {
                it.copy(
                    roots = roots,
                    listing = listing,
                    selectedPath = resolved,
                    loaded = true,
                    loading = false,
                    error = listing.error,
                )
            }
        }
    }

    fun onCreateSubdirectory(folderName: String, onCreated: () -> Unit = {}) {
        val parent = _createWorkspace.value.listing.currentPath.ifBlank { _createWorkspace.value.selectedPath }
        if (parent.isBlank() || folderName.isBlank() || _createWorkspace.value.creatingDir) return
        val nodeAtStart = selection.activeNodeId.value
        _createWorkspace.update { it.copy(creatingDir = true, error = null) }
        viewModelScope.launch {
            val created = runCatching { workEnvRepo.createDirectory("", parent, folderName.trim()) }
                .onFailure { if (it is CancellationException) throw it else MineLog.w("ChatDrawerViewModel", "新建子目录失败: $parent/$folderName", it) }
                .getOrNull()
            if (selection.activeNodeId.value != nodeAtStart || !_createWorkspace.value.visible) {
                _createWorkspace.update { it.copy(creatingDir = false) }
                return@launch
            }
            if (created != null) {
                _createWorkspace.update { it.copy(creatingDir = false) }
                onBrowseCreateDirectory(created)
                onCreated()
            } else {
                _createWorkspace.update { it.copy(creatingDir = false, error = "新建文件夹失败") }
            }
        }
    }

    fun dismissCreateWorkspace() {
        browseJob?.cancel()
        _createWorkspace.value = DrawerCreateWorkspaceState()
    }

    fun confirmCreateWorkspace() {
        val state = _createWorkspace.value
        val name = state.name.trim()
        val path = state.selectedPath.trim()
        if (name.isEmpty() || path.isEmpty() || state.creating) return
        val nodeAtStart = selection.activeNodeId.value
        _createWorkspace.update { it.copy(creating = true, error = null) }
        viewModelScope.launch {
            val result = runCatching { workspaceRepo.create(name = name, path = path) }
                .onFailure { if (it is CancellationException) throw it else MineLog.w("ChatDrawerViewModel", "新建工作区失败: $name", it) }
            if (selection.activeNodeId.value != nodeAtStart) {
                _createWorkspace.update { it.copy(creating = false) }
                return@launch
            }
            val created = result.getOrNull()
            if (created != null) {
                workspaceSwitchJob?.cancel()
                viewState.writeLastWorkspaceId(created.id, nodeAtStart)
                selection.clearDraft(created.id)
                selection.switchWorkspace(created.id, sessionId = null, assistantId = "")
                _createWorkspace.value = DrawerCreateWorkspaceState()
            } else {
                _createWorkspace.update {
                    it.copy(
                        creating = false,
                        error = result.exceptionOrNull()?.message ?: "创建工作区失败",
                    )
                }
            }
        }
    }

    fun onDrawerScrolled(index: Int, offset: Int) {
        if (index == drawerScrollIndex && offset == drawerScrollOffset) return
        drawerScrollIndex = index
        drawerScrollOffset = offset
        val node = activeNodeId
        flushJob?.cancel()
        flushJob = viewModelScope.launch {
            delay(DRAWER_WRITE_DEBOUNCE_MS)
            if (activeNodeId == node) {
                viewState.writeDrawer(drawerScrollIndex, drawerScrollOffset, node)
            }
        }
    }

    override fun onCleared() {
        flushJob?.cancel()
        viewState.writeDrawer(drawerScrollIndex, drawerScrollOffset, activeNodeId)
        super.onCleared()
    }

    fun deleteSession(id: String) = sessionDeletion.delete(listOf(id))

    fun deleteSessions(ids: List<String>) = sessionDeletion.delete(ids)

    fun hasLocationPermission(): Boolean = daylightRepo.hasLocationPermission()

    fun refreshDaylight(force: Boolean = false) {
        viewModelScope.launch { daylightRepo.refreshIfNeeded(force = force) }
    }

    private companion object {
        const val DRAWER_WRITE_DEBOUNCE_MS = 400L
    }
}

internal fun buildWorkspaceOptions(
    sessions: List<ChatSession>,
    workspaces: List<Workspace>,
): List<DrawerWorkspaceOption> {
    val latestAt = HashMap<String, Long>()
    for (session in sessions) {
        val wsId = session.config?.workspaceId.orEmpty()
        if (wsId.isBlank()) continue
        val prev = latestAt[wsId] ?: 0L
        if (session.updatedAt > prev) latestAt[wsId] = session.updatedAt
    }
    return workspaces.sortedByDescending { ws ->
        latestAt[ws.id] ?: ws.createdAt
    }.map { ws ->
        DrawerWorkspaceOption(
            id = ws.id,
            name = ws.name,
            path = ws.path,
            avatar = ws.avatar,
        )
    }
}

internal fun pickLatestSessionForWorkspace(
    sessions: List<ChatSession>,
    workspaces: List<Workspace>,
    workspaceId: String,
): ChatSession? {
    val validIds = workspaces.mapTo(HashSet()) { it.id }
    val defaultId = workspaces.firstOrNull()?.id.orEmpty()
    val target = workspaceId.trim().takeIf { it.isNotEmpty() } ?: return null
    val scoped = sessions.filter { session ->
        val raw = session.config?.workspaceId?.trim().orEmpty()
        val ownerWs = when {
            raw.isNotEmpty() && (validIds.isEmpty() || raw in validIds) -> raw
            else -> defaultId
        }
        ownerWs == target
    }
    return scoped.firstOrNull { it.pinned } ?: scoped.firstOrNull()
}

internal fun filterSessionsForWorkspace(
    sessions: List<ChatSession>,
    workspaces: List<Workspace>,
    assistants: List<Assistant>,
    workspaceId: String,
): List<SessionListItem> {
    val validIds = workspaces.mapTo(HashSet()) { it.id }
    val defaultId = workspaces.firstOrNull()?.id.orEmpty()
    val effectiveWsId = workspaceId.takeIf { it in validIds } ?: defaultId
    if (effectiveWsId.isBlank()) return emptyList()
    val assistantMap = assistants.associateBy { it.id }
    val filtered = sessions.filter { session ->
        val ownerWs = session.config?.workspaceId?.takeIf { it in validIds } ?: defaultId
        ownerWs == effectiveWsId
    }
    val (pinned, regular) = filtered.partition { it.pinned }
    val result = ArrayList<SessionListItem>(filtered.size + 4)
    if (pinned.isNotEmpty()) {
        result += SessionListItem.Header(SessionSectionHeader.Pinned)
        for (session in pinned) {
            result += SessionListItem.Item(
                session = session,
                mountedAssistant = assistantMap[session.assistantId],
            )
        }
    }
    val zone = ZoneId.systemDefault()
    var previousDate: LocalDate? = null
    for (session in regular) {
        val date = Instant.ofEpochMilli(session.updatedAt).atZone(zone).toLocalDate()
        if (date != previousDate) {
            previousDate = date
            result += SessionListItem.Header(SessionSectionHeader.Date(date))
        }
        result += SessionListItem.Item(
            session = session,
            mountedAssistant = assistantMap[session.assistantId],
        )
    }
    return result
}
