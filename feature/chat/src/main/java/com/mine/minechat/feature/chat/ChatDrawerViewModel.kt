package com.mine.minechat.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.feature.chat.viewstate.ChatViewStateStore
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

/**
 * 侧边栏会话列表状态：把「置顶分区头 / 日期分区头 / 会话行」的分组上提到这里完成（对齐 MR ChatDrawerVM 的 insertSeparators）。
 * 会话列表本身仍走 [SessionRepository.observeByAssistant]（按当前助手），分组为纯转换。
 *
 * 构造器 `internal`：参数类型 [ChatViewStateStore] 是模块内实现细节（同 [ChatViewModel] 的先例），
 * 不以公开构造器对外暴露；装配在 `di/ChatModule.kt`（同模块，可见性无碍）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatDrawerViewModel internal constructor(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val viewState: ChatViewStateStore,
    private val sessionDeletion: SessionDeletion,
) : ViewModel() {

    val items: StateFlow<List<SessionListItem>> = selection.currentAssistantId
        .flatMapLatest { id -> sessionRepo.observeByAssistant(id) }
        .map { sessions -> groupSessions(sessions) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 抽屉列表滚动位置（index + 像素偏移）。**刻意用普通字段而非 `mutableStateOf`**：
     * 它只在两处被读——`rememberLazyListState` 的初始值（组合期读一次）与滚动的写入，
     * 若做成 State 则**每个滚动帧都触发 ChatDrawer 整棵重组**（纯为寄存而付渲染代价）。
     * 寄存方放在 VM 而非组件内 remember：Home 由 OverlayScene 改真换页后进 Home 会 dispose 整个 chat 场景。
     *
     * **Phase 3 落盘**：初值改为**构造期同步读 SP**（[ChatViewStateStore.readDrawerIndex]）——
     * 字段初值就是真值，`rememberLazyListState(初始 index, 初始 offset)` 天然拿到，无需「先默认值再纠偏」
     * 那一次可见跳动。写入统一走 [onDrawerScrolled]（`private set` 封死旁路：直接赋值会绕过落盘）。
     */
    var drawerScrollIndex: Int = viewState.readDrawerIndex()
        private set
    var drawerScrollOffset: Int = viewState.readDrawerOffset()
        private set

    private var flushJob: Job? = null

    /**
     * 抽屉滚动回写（[com.mine.minechat.feature.chat.component.SessionDrawerList] 的 `snapshotFlow` 驱动，
     * 每帧都可能来一次）：字段**同步**更新（帧内读写一致），落盘走 **400ms 尾随去抖**——
     * 甩动过程中不写盘、停手 400ms 落一笔。用尾随去抖而非时间戳节流：节流会把甩动的末位位置丢掉，
     * 而末位正是用户停手处。同值早退避免无谓的 job 重建。
     */
    fun onDrawerScrolled(index: Int, offset: Int) {
        if (index == drawerScrollIndex && offset == drawerScrollOffset) return
        drawerScrollIndex = index
        drawerScrollOffset = offset
        flushJob?.cancel()
        flushJob = viewModelScope.launch {
            delay(DRAWER_WRITE_DEBOUNCE_MS)
            viewState.writeDrawer(drawerScrollIndex, drawerScrollOffset)
        }
    }

    /**
     * 离场兜底：本 VM 随 nav entry 销毁（进 Home 真换页 / 退出应用），在飞的去抖写会随 `viewModelScope` 一起取消
     * ⇒ 此处把字段当前值直接 `apply()` 落盘（非阻塞，只写内存 + 排队刷盘），保证「滚完立刻切走」不丢最后一笔。
     */
    override fun onCleared() {
        flushJob?.cancel()
        viewState.writeDrawer(drawerScrollIndex, drawerScrollOffset)
        super.onCleared()
    }

    /** 单删：交给唯一用例（取消生成 + 事务删库 + 附属清理 + 选中回新聊天）。 */
    fun deleteSession(id: String) {
        sessionDeletion.delete(listOf(id))
    }

    /** 多选删：同一用例，一次传整批（子树/配置/附属存储逐个清）。 */
    fun deleteSessions(ids: List<String>) {
        sessionDeletion.delete(ids)
    }

    /** 入参已按 `pinned DESC, updated_at DESC` 排好：置顶块开头插置顶头；非置顶按 LocalDate 变化插日期头。 */
    private fun groupSessions(sessions: List<ChatSession>): List<SessionListItem> {
        val items = ArrayList<SessionListItem>(sessions.size)
        var prev: SessionListItem.Item? = null
        // 置顶头**至多一个**：原先靠「上一条不是置顶」推断，一旦 SQL 顺序交错就会插出两个置顶头 ——
        // LazyColumn 化后重复 key 直接崩溃（非 Lazy 时只是视觉重复）。改用一次性标志位，与入参顺序无关。
        var pinnedHeaderEmitted = false
        for (session in sessions) {
            val item = SessionListItem.Item(session)
            if (session.pinned) {
                if (!pinnedHeaderEmitted) {
                    items += SessionListItem.PinnedHeader
                    pinnedHeaderEmitted = true
                }
            } else {
                val date = session.updatedAt.toLocalDate()
                val prevDate = prev?.session?.updatedAt?.toLocalDate()
                if (prev == null || prev.session.pinned || prevDate != date) {
                    items += SessionListItem.DateHeader(date)
                }
            }
            items += item
            prev = item
        }
        return items
    }

    private fun Long.toLocalDate(): LocalDate =
        Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate()

    private companion object {
        /** 尾随去抖窗口（与消息列表侧的 `SavedScrollRegistry` 同值同理由：停手 400ms 即落一笔）。 */
        const val DRAWER_WRITE_DEBOUNCE_MS = 400L
    }
}