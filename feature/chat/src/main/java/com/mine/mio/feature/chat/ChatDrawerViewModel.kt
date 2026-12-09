package com.mine.mio.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DaylightSchedule
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// 侧边栏新建工作区弹窗状态（含宿主机目录浏览器）。
data class DrawerCreateWorkspaceState(
    val visible: Boolean = false,
    val name: String = "",
    val selectedPath: String = "",
    val roots: HostDirectoryRoots = HostDirectoryRoots(),
    val listing: HostDirectoryListing? = null,
    val loading: Boolean = false,
    val creating: Boolean = false,
    val error: String? = null,
) {
    val canConfirm: Boolean get() = name.isNotBlank() && !creating
}

// 侧边栏状态（逻辑三层：全局 → 工作区 → 会话）：
// 顶部双胶囊承载工作区切换与新建，主体列表只展示当前选中工作区的会话（置顶 + 日期分组）。
class ChatDrawerViewModel internal constructor(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val workEnvRepo: WorkEnvRepository,
    private val assistantRepo: AssistantRepository,
    private val viewState: ChatViewStateStore,
    private val sessionDeletion: SessionDeletion,
    private val daylightRepo: DaylightRepository,
) : ViewModel() {

    val daylight: StateFlow<DaylightSchedule> = daylightRepo.schedule

    private val _createWorkspace = MutableStateFlow(DrawerCreateWorkspaceState())
    val createWorkspace: StateFlow<DrawerCreateWorkspaceState> = _createWorkspace.asStateFlow()

    // 工作区选项列表（日常 + 全部工作区，附带各自会话数与目录路径）。
    val workspaces: StateFlow<List<DrawerWorkspaceOption>> = combine(
        sessionRepo.observeMainSessions(),
        workEnvRepo.workEnvs,
    ) { sessions, workEnvs ->
        buildWorkspaceOptions(sessions, workEnvs)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 当前选中的工作区（工作区被删时自动回退至「日常」）。
    val activeWorkspace: StateFlow<DrawerWorkspaceOption> = combine(
        workspaces,
        selection.currentWorkspaceId,
    ) { options, activeId ->
        options.firstOrNull { it.id == activeId }
            ?: options.firstOrNull { it.isDaily }
            ?: DrawerWorkspaceOption(id = "", name = "", hostPath = "", sessionCount = 0, isDaily = true)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        DrawerWorkspaceOption(id = "", name = "", hostPath = "", sessionCount = 0, isDaily = true),
    )

    // 仅展示当前选中工作区下的主会话（置顶区 + 日期分区 + 角色卡小徽标）。
    val items: StateFlow<List<SessionListItem>> = combine(
        sessionRepo.observeMainSessions(),
        workEnvRepo.workEnvs,
        assistantRepo.assistants,
        selection.currentWorkspaceId,
    ) { sessions, workEnvs, assistants, workspaceId ->
        filterSessionsForWorkspace(sessions, workEnvs, assistants, workspaceId)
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
    }

    fun selectWorkspace(workspaceId: String) {
        selection.selectWorkspace(workspaceId)
    }

    // ---- 侧边栏「+」新建工作区（选目录 + 命名 → 创建并立即切换）----

    fun openCreateWorkspace() {
        _createWorkspace.value = DrawerCreateWorkspaceState(visible = true, loading = true)
        viewModelScope.launch {
            val roots = runCatching { workEnvRepo.browseRoots("") }.getOrDefault(HostDirectoryRoots())
            val startPath = roots.defaultPath
            val listing = runCatching { workEnvRepo.listDirectories("", startPath) }.getOrNull()
            _createWorkspace.update {
                it.copy(
                    roots = roots,
                    listing = listing,
                    selectedPath = listing?.currentPath.orEmpty().ifBlank { startPath },
                    loading = false,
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
            val listing = runCatching { workEnvRepo.listDirectories("", path) }.getOrNull()
            val resolved = listing?.currentPath.orEmpty().ifBlank { path }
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
                    loading = false,
                )
            }
        }
    }

    fun onUsePrivateDirectory() {
        _createWorkspace.update { it.copy(selectedPath = "", error = null) }
    }

    fun onCreateSubdirectory(folderName: String) {
        val parent = _createWorkspace.value.listing?.currentPath
            ?.takeIf { it.isNotBlank() }
            ?: _createWorkspace.value.selectedPath
        if (parent.isBlank() || folderName.isBlank()) return
        viewModelScope.launch {
            val created = runCatching { workEnvRepo.createDirectory("", parent, folderName.trim()) }.getOrNull()
            if (created != null) {
                onBrowseCreateDirectory(created)
            } else {
                _createWorkspace.update { it.copy(error = "新建目录失败") }
            }
        }
    }

    fun dismissCreateWorkspace() {
        _createWorkspace.value = DrawerCreateWorkspaceState()
    }

    fun confirmCreateWorkspace() {
        val state = _createWorkspace.value
        val name = state.name.trim()
        if (name.isEmpty() || state.creating) return
        _createWorkspace.update { it.copy(creating = true, error = null) }
        viewModelScope.launch {
            val result = runCatching {
                val path = state.selectedPath.trim()
                if (path.isNotEmpty()) {
                    workEnvRepo.createHost(name = name, hostPath = path, directAccess = true)
                } else {
                    workEnvRepo.create(name)
                }
            }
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
    workEnvs: List<WorkEnv>,
): List<DrawerWorkspaceOption> {
    val validIds = workEnvs.mapTo(HashSet()) { it.id }
    val counts = HashMap<String, Int>()
    val latestAt = HashMap<String, Long>()
    for (session in sessions) {
        val wsId = session.config?.workenvId?.takeIf { it in validIds }.orEmpty()
        counts[wsId] = (counts[wsId] ?: 0) + 1
        val prev = latestAt[wsId] ?: 0L
        if (session.updatedAt > prev) latestAt[wsId] = session.updatedAt
    }
    val daily = DrawerWorkspaceOption(
        id = "",
        name = "",
        hostPath = "",
        sessionCount = counts[""] ?: 0,
        isDaily = true,
    )
    val ordered = workEnvs.sortedByDescending { env ->
        latestAt[env.id] ?: env.createdAt
    }.map { env ->
        DrawerWorkspaceOption(
            id = env.id,
            name = env.name,
            hostPath = env.hostPath,
            sessionCount = counts[env.id] ?: 0,
            isDaily = false,
        )
    }
    return listOf(daily) + ordered
}

internal fun filterSessionsForWorkspace(
    sessions: List<ChatSession>,
    workEnvs: List<WorkEnv>,
    assistants: List<Assistant>,
    workspaceId: String,
): List<SessionListItem> {
    val validIds = workEnvs.mapTo(HashSet()) { it.id }
    val effectiveWsId = workspaceId.takeIf { it in validIds }.orEmpty()
    val assistantMap = assistants.associateBy { it.id }
    val filtered = sessions.filter { session ->
        val ownerWs = session.config?.workenvId?.takeIf { it in validIds }.orEmpty()
        ownerWs == effectiveWsId
    }
    val (pinned, regular) = filtered.partition { it.pinned }
    val result = ArrayList<SessionListItem>(filtered.size)
    pinned.forEachIndexed { index, session ->
        result += SessionListItem.Item(
            session = session,
            header = if (index == 0) SessionSectionHeader.Pinned else null,
            mountedAssistant = assistantMap[session.assistantId],
        )
    }
    val zone = ZoneId.systemDefault()
    var previousDate: LocalDate? = null
    for (session in regular) {
        val date = Instant.ofEpochMilli(session.updatedAt).atZone(zone).toLocalDate()
        val header = if (date != previousDate) SessionSectionHeader.Date(date) else null
        previousDate = date
        result += SessionListItem.Item(
            session = session,
            header = header,
            mountedAssistant = assistantMap[session.assistantId],
        )
    }
    return result
}
