package com.mine.mio.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DaylightSchedule
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// 侧边栏会话列表状态：把「置顶分区头 / 日期分区头 / 会话行」的分组上提到这里完成。
// 会话列表走 SessionRepository.observeByAssistant（按当前助手），分组为纯转换；构造器 internal（装配在 di/ChatModule.kt）。
@OptIn(ExperimentalCoroutinesApi::class)
class ChatDrawerViewModel internal constructor(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val viewState: ChatViewStateStore,
    private val sessionDeletion: SessionDeletion,
    private val daylightRepo: DaylightRepository,
) : ViewModel() {

    val daylight: StateFlow<DaylightSchedule> = daylightRepo.schedule

    val items: StateFlow<List<SessionListItem>> = selection.currentAssistantId
        .flatMapLatest { id -> sessionRepo.observeByAssistant(id) }
        .map { sessions -> groupSessions(sessions) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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

    // 入参已按 pinned DESC, updated_at DESC 排好：分区头附着在每组首条会话上，删除分区末条时头与行同帧原子退场。
    private fun groupSessions(sessions: List<ChatSession>): List<SessionListItem> {
        val items = ArrayList<SessionListItem>(sessions.size)
        val zone = ZoneId.systemDefault()
        var previousDate: LocalDate? = null
        var pinnedHeaderEmitted = false
        for (session in sessions) {
            val header = if (session.pinned) {
                previousDate = null
                if (!pinnedHeaderEmitted) {
                    pinnedHeaderEmitted = true
                    SessionSectionHeader.Pinned
                } else null
            } else {
                val date = Instant.ofEpochMilli(session.updatedAt).atZone(zone).toLocalDate()
                val dateHeader = if (date != previousDate) SessionSectionHeader.Date(date) else null
                previousDate = date
                dateHeader
            }
            items += SessionListItem.Item(session = session, header = header)
        }
        return items
    }

    private companion object {
        // 尾随去抖窗口（与消息列表侧 SavedScrollRegistry 同值：停手 400ms 即落一笔）。
        const val DRAWER_WRITE_DEBOUNCE_MS = 400L
    }
}
