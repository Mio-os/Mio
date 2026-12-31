package com.mine.mio.feature.chat.background

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RestoreCheckpointResult
import com.mine.mio.core.model.WorkspaceCheckpoint
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

// 当前会话的直属子代理、运行状态与后台作业（严格按 sessionId 隔离，不跨会话串流；唯一全局项是共享浏览器）。
@OptIn(ExperimentalCoroutinesApi::class)
// 构造器 internal：参数含模块内实现细节（SessionDeletion），对外只暴露流与动作
class BackgroundCenterViewModel internal constructor(
    private val selection: ChatSelection,
    private val sessions: SessionRepository,
    private val jobCenter: BackgroundJobCenter,
    private val presentation: AgentPresentation,
    // 删除子会话走唯一用例（墓碑/取消在飞/事务删库/附属清理），UI 只触发
    private val sessionDeletion: com.mine.mio.feature.chat.SessionDeletionPort,
) : ViewModel() {

    private val scoped = SessionBackgroundScope(sessions, jobCenter, presentation)

    val children: StateFlow<List<ChatSession>> = selection.selectedSessionId
        .flatMapLatest { sid -> scoped.childrenFor(sid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val runningSubagentIds: StateFlow<Set<String>> = scoped.runningIdsOf(children)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    // 严格按当前会话过滤的后台作业（新会话 null 或其他会话绝不展示旧会话作业）
    val jobs: StateFlow<List<BackgroundJobSnapshot>> =
        combine(selection.selectedSessionId, jobCenter.jobs) { sid, all ->
            filterSessionJobs(sid, all)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 按页面显式 sessionId 订阅（主聊天与子代理页共用同一套归属规则，天然支持未来多层嵌套）。
    fun childrenFor(sessionId: String?): Flow<List<ChatSession>> = scoped.childrenFor(sessionId)

    fun runningSubagentIdsFor(sessionId: String?): Flow<Set<String>> = scoped.runningSubagentIdsFor(sessionId)

    fun jobsFor(sessionId: String?): Flow<List<BackgroundJobSnapshot>> = scoped.jobsFor(sessionId)

    fun currentJobsFor(sessionId: String?): List<BackgroundJobSnapshot> = scoped.currentJobsFor(sessionId)

    fun cancelJob(id: String) = jobCenter.cancel(id)

    suspend fun readJobOutput(id: String): String = jobCenter.readOutput(id)

    // 删除一个子会话（连带其消息/附属数据；规则全在 SessionDeletion）
    fun deleteSubagent(id: String) {
        if (id.isBlank()) return
        sessionDeletion.delete(listOf(id))
    }

    suspend fun loadCheckpoints(sessionId: String?): List<WorkspaceCheckpoint> {
        if (sessionId.isNullOrBlank()) return emptyList()
        return try {
            sessions.listCheckpoints(sessionId, limit = 50)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("BackgroundCenterVM", "加载检查点失败: sessionId=$sessionId", e)
            emptyList()
        }
    }

    suspend fun restoreCheckpoint(sessionId: String, checkpointId: String): Result<RestoreCheckpointResult> = try {
        Result.success(sessions.restoreCheckpoint(sessionId, checkpointId))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w("BackgroundCenterVM", "恢复检查点失败: sessionId=$sessionId, checkpointId=$checkpointId", e)
        Result.failure(e)
    }
}

// 纯会话作用域查询器：按显式 sessionId 严格收敛直属子代理、运行态与后台作业。
@OptIn(ExperimentalCoroutinesApi::class)
internal class SessionBackgroundScope(
    private val sessions: SessionRepository,
    private val jobCenter: BackgroundJobCenter,
    private val presentation: AgentPresentation,
) {
    fun childrenFor(sessionId: String?): Flow<List<ChatSession>> =
        if (sessionId.isNullOrBlank()) flowOf(emptyList()) else sessions.observeChildren(sessionId)

    fun runningSubagentIdsFor(sessionId: String?): Flow<Set<String>> =
        if (sessionId.isNullOrBlank()) flowOf(emptySet()) else runningIdsOf(childrenFor(sessionId))

    fun jobsFor(sessionId: String?): Flow<List<BackgroundJobSnapshot>> =
        if (sessionId.isNullOrBlank()) flowOf(emptyList())
        else jobCenter.jobs.map { all -> filterSessionJobs(sessionId, all) }

    fun currentJobsFor(sessionId: String?): List<BackgroundJobSnapshot> =
        filterSessionJobs(sessionId, jobCenter.jobs.value)

    fun runningIdsOf(source: Flow<List<ChatSession>>): Flow<Set<String>> =
        source.map { rows -> rows.map { it.id } }.distinctUntilChanged().flatMapLatest { ids ->
            if (ids.isEmpty()) flowOf(emptySet()) else combine(ids.map { id ->
                presentation.running(id).map { running -> id.takeIf { running } }
            }) { running -> running.filterNotNull().toSet() }
        }
}

internal fun filterSessionJobs(
    sessionId: String?,
    all: List<BackgroundJobSnapshot>,
): List<BackgroundJobSnapshot> {
    if (sessionId.isNullOrBlank()) return emptyList()
    return all.filter { it.sessionId == sessionId }
}
