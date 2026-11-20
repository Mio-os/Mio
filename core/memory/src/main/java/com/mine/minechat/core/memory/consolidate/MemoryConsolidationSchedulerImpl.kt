package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.MaintenanceGate
import com.mine.minechat.core.domain.automation.AutomationRoundsCounter
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.resolveMemoryOwner
import com.mine.minechat.core.memory.dao.MemoryRunDao
import com.mine.minechat.core.memory.store.toDomain
import com.mine.minechat.core.memory.store.toEntity
import com.mine.minechat.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*

internal class MemoryConsolidationSchedulerImpl(
    private val consolidator: MemoryConsolidator,
    private val runDao: MemoryRunDao,
    private val sessionRepo: SessionRepository,
) : MemoryConsolidationScheduler, AutomationRoundsCounter {
    private val state = MutableStateFlow<Map<MemoryScope, MemoryConsolidationStatus>>(emptyMap())

    override suspend fun pendingTurns(sessionId: String) = countPendingTurns(consolidator.pending(sessionId))

    override suspend fun consolidateSession(sessionId: String) = runSession(sessionId, null)
    override suspend fun consolidateSession(sessionId: String, task: AutomationTask) = runSession(sessionId, task)
    override suspend fun review(sessionId: String, firstMessage: String, lastMessage: String) =
        runSession(sessionId, null, firstMessage to lastMessage)

    private suspend fun runSession(id: String, task: AutomationTask?, range: Pair<String, String>? = null): MemoryConsolidationRun {
        val root = sessionRepo.resolveMemoryOwner(id)?.sessionId
            ?: return skippedRun(MemoryScope.session(id), System.currentTimeMillis(), "来源会话已删除")
        return tracked(MemoryScope.session(root)) { consolidator.conversation(root, task, manual = task == null, range) }
    }

    override suspend fun organize(scope: MemoryScope) {
        if (scope.type == MemoryScopeType.SESSION) runSession(scope.id, null)
        else tracked(scope) { consolidator.files(scope) }
    }

    private suspend fun tracked(scope: MemoryScope, work: suspend () -> MemoryConsolidationRun): MemoryConsolidationRun {
        val start = System.currentTimeMillis()
        if (MaintenanceGate.isActive()) return skippedRun(scope, start, "维护窗口")
        while (true) {
            val current = state.value
            if (current[scope]?.running == true) return skippedRun(scope, start, "该范围正在整理")
            if (state.compareAndSet(current, current + (scope to MemoryConsolidationStatus(running = true)))) break
        }
        var last: MemoryConsolidationRun? = null
        try {
            val run = try { work() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                failedRun(scope, start, e.message ?: e.javaClass.simpleName)
            }
            if (run.skippedReason == null) runDao.insert(run.toEntity())
            last = run
            return run
        } finally {
            state.update { it + (scope to MemoryConsolidationStatus(lastRun = last)) }
        }
    }

    override fun statusFlow(scope: MemoryScope) = combine(state, runDao.runsByScope(scope.type.name, scope.id)) { current, runs ->
        current[scope] ?: MemoryConsolidationStatus(lastRun = runs.firstOrNull()?.toDomain())
    }

    override suspend fun sweepDerived(cutoff: Long) {
        if (MaintenanceGate.isActive()) return
        sessionRepo.sweepDerivedSessions(cutoff)
        runDao.deleteExpiredBefore(cutoff)
        runDao.deleteExpiredWindowReceipts(cutoff)
    }
}
