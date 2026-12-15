package com.mine.mio.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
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
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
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
    private val sessionDeletion: SessionDeletion,
    private val daylightRepo: DaylightRepository,
) : ViewModel() {

    val daylight: StateFlow<DaylightSchedule> = daylightRepo.schedule

    private val _createWorkspace = MutableStateFlow(DrawerCreateWorkspaceState())
    val createWorkspace: StateFlow<DrawerCreateWorkspaceState> = _createWorkspace.asStateFlow()

    val workspaces: StateFlow<List<DrawerWorkspaceOption>> = combine(
        sessionRepo.observeMainSessions(),
        workspaceRepo.workspaces,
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
        sessionRepo.observeMainSessions(),
        workspaceRepo.workspaces.onStart { emit(emptyList()) },
        assistantRepo.assistants.onStart { emit(emptyList()) },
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

    init {
        viewModelScope.launch {
            selection.activeNodeId.collect { nextNodeId ->
                if (nextNodeId == activeNodeId) return@collect
                flushJob?.cancel()
                viewState.writeDrawer(drawerScrollIndex, drawerScrollOffset, activeNodeId)
                activeNodeId = nextNodeId
                drawerScrollIndex = viewState.readDrawerIndex(nextNodeId)
                drawerScrollOffset = viewState.readDrawerOffset(nextNodeId)
            }
        }
        // 确保当前选中的工作区始终指向有效真实工作区（首次启动或原工作区被删时自动切至首个工作区）。
        viewModelScope.launch {
            workspaceRepo.workspaces.collect { list ->
                val current = selection.currentWorkspaceId.value
                if (list.isNotEmpty() && list.none { it.id == current }) {
                    selection.selectWorkspace(list.first().id)
                }
            }
        }
    }

    fun selectWorkspace(workspaceId: String) {
        selection.selectWorkspace(workspaceId)
    }

    fun renameWorkspace(workspaceId: String, name: String) {
        val clean = name.trim()
        if (workspaceId.isBlank() || clean.isEmpty()) return
        viewModelScope.launch { workspaceRepo.rename(workspaceId, clean) }
    }

    fun updateWorkspaceAvatar(workspaceId: String, avatar: String) {
        if (workspaceId.isBlank()) return
        viewModelScope.launch { workspaceRepo.updateAvatar(workspaceId, avatar.trim()) }
    }

    fun deleteWorkspace(workspaceId: String) {
        if (workspaceId.isBlank()) return
        viewModelScope.launch {
            workspaceRepo.delete(workspaceId)
            runCatching { memoryRepo.deleteScopeFiles(MemoryScope.workspace(workspaceId)) }
        }
    }

    // ---- 侧边栏「+」新建工作区（命名 + 真实目录浏览 → 创建并立即切换）----

    fun openCreateWorkspace() {
        _createWorkspace.value = DrawerCreateWorkspaceState(visible = true, loading = true)
        viewModelScope.launch {
            val roots = runCatching { workEnvRepo.browseRoots("") }.getOrDefault(HostDirectoryRoots())
            val startPath = roots.defaultPath
            val listing = runCatching { workEnvRepo.listDirectories("", startPath) }
                .getOrDefault(HostDirectoryListing(currentPath = startPath, error = "读取目录失败"))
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
        _createWorkspace.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val listing = runCatching { workEnvRepo.listDirectories("", path) }
                .getOrDefault(HostDirectoryListing(currentPath = path, error = "读取目录失败"))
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
        val activePath = _createWorkspace.value.listing.currentPath.ifBlank { _createWorkspace.value.selectedPath }
        _createWorkspace.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val roots = runCatching { workEnvRepo.browseRoots("") }.getOrDefault(_createWorkspace.value.roots)
            val targetPath = activePath.ifBlank { roots.defaultPath }
            val listing = runCatching { workEnvRepo.listDirectories("", targetPath) }
                .getOrDefault(HostDirectoryListing(currentPath = targetPath, error = "刷新目录失败"))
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
        _createWorkspace.update { it.copy(creatingDir = true, error = null) }
        viewModelScope.launch {
            val created = runCatching { workEnvRepo.createDirectory("", parent, folderName.trim()) }.getOrNull()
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
        _createWorkspace.value = DrawerCreateWorkspaceState()
    }

    fun confirmCreateWorkspace() {
        val state = _createWorkspace.value
        val name = state.name.trim()
        val path = state.selectedPath.trim()
        if (name.isEmpty() || path.isEmpty() || state.creating) return
        _createWorkspace.update { it.copy(creating = true, error = null) }
        viewModelScope.launch {
            val result = runCatching { workspaceRepo.create(name = name, path = path) }
            val created = result.getOrNull()
            if (created != null) {
                selection.selectWorkspace(created.id)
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
