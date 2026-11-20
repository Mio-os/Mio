package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.automation.AutomationDelivery
import com.mine.minechat.core.domain.automation.AutomationDeliveryClaim
import com.mine.minechat.core.domain.automation.AutomationDeliveryLedger
import com.mine.minechat.core.domain.automation.AutomationDeliveryResult
import com.mine.minechat.core.domain.automation.AutomationTurnPort
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class AutomationRunDelivery(
    private val sessions: SessionRepository,
    private val ledger: AutomationDeliveryLedger,
    private val turns: Lazy<AutomationTurnPort>,
    private val scope: CoroutineScope,
) {
    suspend fun reconcile(configured: (suspend (AutomationRun, AutomationDeliveryResult) -> AutomationDeliveryResult)? = null) {
        for (run in ledger.unfinished()) {
            val result = turns.value.recoveredResult(requireNotNull(run.kernelRunId))
                ?: AutomationDeliveryResult(AutomationRunStatus.FAILED, "INTERRUPTED")
            ledger.finish(run.settled(if (run.triggerKey != null && configured != null) configured(run, result) else result))
        }
    }

    suspend fun wakeSession(task: AutomationTask, claim: AutomationDeliveryClaim?) {
        val session = sessions.getById(task.anchorId)
        if (session == null) {
            recordSkip(task, claim, task.anchorId, "目标会话已不存在。")
            return
        }
        val run = AutomationRun(taskId = task.id, sessionId = session.id, startedAt = System.currentTimeMillis(),
            kernelRunId = UUID.randomUUID().toString())
        val id = ledger.begin(task, claim, run) ?: return
        scope.launch { deliver(task, run.copy(id = id)) }
    }

    private suspend fun deliver(task: AutomationTask, run: AutomationRun) {
        val result = try {
            turns.value.submit(AutomationDelivery(requireNotNull(run.kernelRunId), task.id, requireNotNull(run.sessionId),
                "[自动化] ${task.title}", useFrozenConfig = false))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AutomationDeliveryResult(AutomationRunStatus.FAILED, e.message ?: "DELIVERY_FAILED")
        }
        ledger.finish(run.settled(result))
    }

    suspend fun recordSkip(task: AutomationTask, claim: AutomationDeliveryClaim?, sessionId: String?, reason: String) {
        ledger.begin(task, claim, skipped(task, sessionId, reason))
    }

    private fun skipped(task: AutomationTask, sessionId: String?, reason: String): AutomationRun {
        val now = System.currentTimeMillis()
        return AutomationRun(taskId = task.id, sessionId = sessionId, startedAt = now,
            finishedAt = now, status = AutomationRunStatus.SKIPPED, error = reason)
    }

    private fun AutomationRun.settled(result: AutomationDeliveryResult): AutomationRun {
        val ended = System.currentTimeMillis()
        return copy(status = result.status, error = result.reason, finishedAt = ended, durationMs = ended - startedAt)
    }
}
