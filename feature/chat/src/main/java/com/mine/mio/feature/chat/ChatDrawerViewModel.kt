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
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// 侧边栏会话列表状态（逻辑三层：全局 → 工作区 → 会话）：
// 订阅全部主会话 + 工作区 + 角色卡，按置顶区 + 各工作区折叠组 + 日常组投影，彻底解绑助手树。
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

    // 折叠中的工作区 ID 集合（"" 代表「日常」分组）。
    private val collapsedWorkspaces = MutableStateFlow<Set<String>>(emptySet())

    val items: StateFlow<List<SessionListItem>> = combine(
        sessionRepo.observeMainSessions(),
        workEnvRepo.workEnvs,
        assistantRepo.assistants,
        collapsedWorkspaces,
    ) { sessions, workEnvs, assistants, collapsed ->
        groupSessionsByWorkspace(sessions, workEnvs, assistants, collapsed)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var activeNodeId: String = selection.activeNodeId.value

    // 抽屉列表滚动位置（index + 像素偏移）。刻意用普通字段而非 State：只在组合期读一次 + 滚动写入，
    // 做成 State 会让每个滚动帧触发整棵重组。初值 = 构造期同步读当前节点 SP；切节点先刷旧桶再读新桶。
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

    fun toggleWorkspace(workspaceId: String) {
        collapsedWorkspaces.update { current ->
            if (workspaceId in current) current - workspaceId else current + workspaceId
        }
    }

    // 抽屉滚动回写（snapshotFlow 驱动，每帧都可能来）：字段同步更新，落盘走 400ms 尾随去抖——
    // 停手 400ms 落一笔且不丢末位。同值早退避免无谓的 job 重建。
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

    // 离场兜底：VM 销毁时把字段当前值直接落盘，保证「滚完立刻切走」不丢最后一笔。
    override fun onCleared() {
        flushJob?.cancel()
        viewState.writeDrawer(drawerScrollIndex, drawerScrollOffset, activeNodeId)
        super.onCleared()
    }

    // 单删：交给唯一用例（取消生成 + 事务删库 + 附属清理 + 删中选中则回退/回新聊天）。
    fun deleteSession(id: String) {
        sessionDeletion.delete(listOf(id))
    }

    // 多选删：同一用例，一次传整批。
    fun deleteSessions(ids: List<String>) {
        sessionDeletion.delete(ids)
    }

    fun hasLocationPermission(): Boolean = daylightRepo.hasLocationPermission()

    // 抽屉展开按需刷新（force=false）或点击/授权后强制刷新（force=true）
    fun refreshDaylight(force: Boolean = false) {
        viewModelScope.launch { daylightRepo.refreshIfNeeded(force = force) }
    }

    private companion object {
        // 尾随去抖窗口（与消息列表侧 SavedScrollRegistry 同值：停手 400ms 即落一笔）。
        const val DRAWER_WRITE_DEBOUNCE_MS = 400L
    }
}

internal fun groupSessionsByWorkspace(
    sessions: List<ChatSession>,
    workEnvs: List<WorkEnv>,
    assistants: List<Assistant>,
    collapsed: Set<String>,
): List<SessionListItem> {
    val assistantMap = assistants.associateBy { it.id }
    val workEnvIds = workEnvs.mapTo(HashSet()) { it.id }
    val (pinned, regular) = sessions.partition { it.pinned }
    val result = ArrayList<SessionListItem>(sessions.size + workEnvs.size + 1)

    // 置顶会话始终浮在最上方，跨工作区一键直达。
    pinned.forEachIndexed { index, session ->
        result += SessionListItem.Item(
            session = session,
            header = if (index == 0) SessionSectionHeader.Pinned else null,
            mountedAssistant = assistantMap[session.assistantId],
        )
    }

    // 未创建任何工作区时，沿用简洁日期分组（今天/昨天/月日），减少视觉噪音。
    if (workEnvs.isEmpty()) {
        appendDateGrouped(regular, assistantMap, result)
        return result
    }

    val byWorkspace = regular.groupBy { session ->
        session.config?.workenvId?.takeIf { it in workEnvIds }.orEmpty()
    }

    // 日常（无绑定工作区）分组放首位，方便随手聊天。
    val dailySessions = byWorkspace[""].orEmpty()
    val dailyCollapsed = "" in collapsed
    result += SessionListItem.WorkspaceHeader(
        workspaceId = "",
        title = "",
        count = dailySessions.size,
        collapsed = dailyCollapsed,
        isDaily = true,
    )
    if (!dailyCollapsed) {
        dailySessions.forEach { session ->
            result += SessionListItem.Item(
                session = session,
                mountedAssistant = assistantMap[session.assistantId],
            )
        }
    }

    // 各工作区按最近活跃会话时间倒序排列（无会话的工作区按创建时间倒序，仍保留 + 入口）。
    val orderedEnvs = workEnvs.sortedByDescending { env ->
        byWorkspace[env.id]?.maxOfOrNull { it.updatedAt } ?: env.createdAt
    }
    for (env in orderedEnvs) {
        val envSessions = byWorkspace[env.id].orEmpty()
        val isCollapsed = env.id in collapsed
        result += SessionListItem.WorkspaceHeader(
            workspaceId = env.id,
            title = env.name,
            count = envSessions.size,
            collapsed = isCollapsed,
            isDaily = false,
        )
        if (!isCollapsed) {
            envSessions.forEach { session ->
                result += SessionListItem.Item(
                    session = session,
                    mountedAssistant = assistantMap[session.assistantId],
                )
            }
        }
    }
    return result
}

private fun appendDateGrouped(
    sessions: List<ChatSession>,
    assistantMap: Map<String, Assistant>,
    out: MutableList<SessionListItem>,
) {
    val zone = ZoneId.systemDefault()
    var previousDate: LocalDate? = null
    for (session in sessions) {
        val date = Instant.ofEpochMilli(session.updatedAt).atZone(zone).toLocalDate()
        val header = if (date != previousDate) SessionSectionHeader.Date(date) else null
        previousDate = date
        out += SessionListItem.Item(
            session = session,
            header = header,
            mountedAssistant = assistantMap[session.assistantId],
        )
    }
}
