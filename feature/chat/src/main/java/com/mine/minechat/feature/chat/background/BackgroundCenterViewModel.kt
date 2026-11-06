package com.mine.minechat.feature.chat.background

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.BackgroundJobCenter
import com.mine.minechat.core.domain.tool.BackgroundJobSnapshot
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

// 后台中心 VM：三源合一——本会话子代理（真会话列表 + 运行集）、后台作业（引擎状态流）、
// 记忆沉淀（本会话路状态 + 本会话沉淀历史）。纯派生不落库；作业取消直通引擎注册表。
@OptIn(ExperimentalCoroutinesApi::class)
// 构造器 internal：参数含模块内实现细节（SessionDeletion），对外只暴露流与动作
class BackgroundCenterViewModel internal constructor(
    private val selection: ChatSelection,
    private val sessions: SessionRepository,
    private val jobCenter: BackgroundJobCenter,
    private val scheduler: MemoryConsolidationScheduler,
    private val memoryRepo: MemoryRepository,
    liveBus: SubagentLiveBus,
    // 删除子会话走唯一用例（墓碑/取消在飞/事务删库/附属清理），UI 只触发
    private val sessionDeletion: com.mine.minechat.feature.chat.SessionDeletion,
) : ViewModel() {

    // 本会话名下的直接子会话（observeChildren 真会话列表）
    val children: StateFlow<List<ChatSession>> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(emptyList()) else sessions.observeChildren(sid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 运行中的子会话 id 集（实时增量总线）
    val runningSubagentIds: StateFlow<Set<String>> = liveBus.runningIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    // 全部后台作业（新在前）
    val jobs: StateFlow<List<BackgroundJobSnapshot>> = jobCenter.jobs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 本会话路沉淀状态（null = 无选中会话；只供菜单行「沉淀中」）
    val sessionStatus: StateFlow<MemoryConsolidationStatus?> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null) else scheduler.statusFlow(MemoryScope.session(sid))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // 本会话沉淀历史（与「本会话记忆」页历史弹窗同一份 run 列表）
    val sessionRuns: StateFlow<List<MemoryConsolidationRun>> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(emptyList()) else memoryRepo.runsFlow(MemoryScope.session(sid))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 取消一个运行中的后台作业（未知/已结束幂等 no-op）
    fun cancelJob(id: String) = jobCenter.cancel(id)

    // 删除一个子会话（连带其消息/附属数据；规则全在 SessionDeletion）
    fun deleteSubagent(id: String) {
        if (id.isBlank()) return
        sessionDeletion.delete(listOf(id))
    }
}
