package com.mine.mio.feature.chat.background

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.ActiveBackgroundRun
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.model.ChatSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

// 本会话的子代理、运行状态和后台作业。
@OptIn(ExperimentalCoroutinesApi::class)
// 构造器 internal：参数含模块内实现细节（SessionDeletion），对外只暴露流与动作
class BackgroundCenterViewModel internal constructor(
    private val selection: ChatSelection,
    private val sessions: SessionRepository,
    private val jobCenter: BackgroundJobCenter,
    presentation: com.mine.mio.core.domain.session.AgentPresentation,
    // 删除子会话走唯一用例（墓碑/取消在飞/事务删库/附属清理），UI 只触发
    private val sessionDeletion: com.mine.mio.feature.chat.SessionDeletion,
) : ViewModel() {

    val children: StateFlow<List<ChatSession>> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(emptyList()) else sessions.observeChildren(sid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val runningSubagentIds = children.map { rows -> rows.map { it.id } }.distinctUntilChanged().flatMapLatest { ids ->
        if (ids.isEmpty()) flowOf(emptySet()) else combine(ids.map { id ->
            presentation.running(id).map { running -> id.takeIf { running } }
        }) { running -> running.filterNotNull().toSet() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    // 正在后台运行的非本会话子代理自动化 Run（消除静默自动化不可见盲区）
    val activeAutomationRuns: StateFlow<List<ActiveBackgroundRun>> =
        combine(presentation.activeAutomationRuns, children) { runs, childList ->
            val childIds = childList.mapTo(hashSetOf()) { it.id }
            runs.filter { it.sessionId !in childIds }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 全部后台作业（新在前）
    val jobs: StateFlow<List<BackgroundJobSnapshot>> = jobCenter.jobs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun cancelJob(id: String) = jobCenter.cancel(id)

    suspend fun readJobOutput(id: String): String = jobCenter.readOutput(id)

    // 删除一个子会话（连带其消息/附属数据；规则全在 SessionDeletion）
    fun deleteSubagent(id: String) {
        if (id.isBlank()) return
        sessionDeletion.delete(listOf(id))
    }
}
