package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.automation.AutomationDelivery
import com.mine.minechat.core.domain.automation.AutomationDeliveryClaim
import com.mine.minechat.core.domain.automation.AutomationDeliveryLedger
import com.mine.minechat.core.domain.automation.AutomationDeliveryResult
import com.mine.minechat.core.domain.automation.AutomationTurnPort
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class AutomationRunDelivery(
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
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

    suspend fun dispatch(task: AutomationTask, roundSessionId: String?, claim: AutomationDeliveryClaim?) {
        val targets = when {
            roundSessionId != null -> listOf(Target(sessionId = roundSessionId))
            task.anchorType == "SESSION" -> listOf(Target(sessionId = task.anchorId))
            task.anchorType == "ASSISTANT" -> listOf(Target(assistantId = task.anchorId))
            else -> assistants.assistantsNow().mapNotNull { it.id }
                .filterNot { it == SYSTEM_ASSISTANT_ID }.map { Target(assistantId = it) }
        }
        val now = System.currentTimeMillis()
        val planned = targets.map { target ->
            val available = target.sessionId?.let { sessions.getById(it) != null }
                ?: (assistants.getById(requireNotNull(target.assistantId)) != null)
            val draft = if (available) {
                AutomationRun(taskId = task.id, sessionId = target.sessionId,
                    startedAt = now, kernelRunId = UUID.randomUUID().toString())
            } else skipped(task, target.sessionId, "目标会话或助手已不存在。")
            target to draft
        }
        if (planned.isEmpty()) {
            recordSkip(task, claim, roundSessionId, "没有可投递的助手。")
            return
        }
        val ids = ledger.begin(task, claim, planned.map { it.second })
        planned.zip(ids).forEach { (plan, id) ->
            val (target, draft) = plan
            if (draft.kernelRunId != null) scope.launch { deliver(task, target, draft.copy(id = id)) }
        }
    }

    private suspend fun deliver(task: AutomationTask, target: Target, run: AutomationRun) {
        var entry = run
        val result = try {
            val session = target.sessionId ?: createSession(task, requireNotNull(target.assistantId))
            if (entry.sessionId != session) {
                entry = entry.copy(sessionId = session)
                ledger.setTarget(run.id, session)
            }
            val delivery = AutomationDelivery(
                requireNotNull(run.kernelRunId), task.id, session,
                if (target.assistantId != null) "自动化任务已触发。" else "[自动化] ${task.title}",
                useFrozenConfig = target.assistantId != null,
            )
            turns.value.submit(delivery)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AutomationDeliveryResult(AutomationRunStatus.FAILED, e.message ?: "DELIVERY_FAILED")
        }
        ledger.finish(entry.settled(result))
    }

    suspend fun recordSkip(task: AutomationTask, claim: AutomationDeliveryClaim?, sessionId: String?, reason: String) {
        ledger.begin(task, claim, listOf(skipped(task, sessionId, reason)))
    }

    private fun skipped(task: AutomationTask, sessionId: String?, reason: String): AutomationRun {
        val now = System.currentTimeMillis()
        return AutomationRun(taskId = task.id, sessionId = sessionId, startedAt = now,
            finishedAt = now, status = AutomationRunStatus.SKIPPED, error = reason)
    }

    private data class Target(val sessionId: String? = null, val assistantId: String? = null)

    private suspend fun createSession(task: AutomationTask, assistantId: String): String {
        val id = UUID.randomUUID().toString()
        sessions.createWithBaseline(
            ChatSession(id = id, title = task.title, assistantId = assistantId),
            AgentConfigResolver.forAutomation(task),
            AgentConfigSource(AgentConfigScope.AUTOMATION, task.id),
        )
        return id
    }

    private fun AutomationRun.settled(result: AutomationDeliveryResult): AutomationRun {
        val ended = System.currentTimeMillis()
        return copy(status = result.status, error = result.reason, finishedAt = ended, durationMs = ended - startedAt)
    }
}
