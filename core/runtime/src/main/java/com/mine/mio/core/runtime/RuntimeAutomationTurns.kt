package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.automation.AutomationDelivery
import com.mine.mio.core.domain.automation.AutomationDeliveryResult
import com.mine.mio.core.domain.automation.AutomationTurnPort
import com.mine.mio.core.domain.session.ActiveBackgroundRun
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.kernel.RunRecord
import com.mine.mio.core.kernel.RunState
import com.mine.mio.core.model.AutomationRunStatus
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class RuntimeAutomationTurns(private val runtime: AgentRuntime) : AutomationTurnPort {
    private val _activeRuns = MutableStateFlow<List<ActiveBackgroundRun>>(emptyList())
    val activeRuns: StateFlow<List<ActiveBackgroundRun>> = _activeRuns.asStateFlow()

    override suspend fun submit(delivery: AutomationDelivery): AutomationDeliveryResult {
        val kernel = runtime.awaitReady()
        val entry = ActiveBackgroundRun(
            runId = delivery.runId,
            sessionId = delivery.sessionId,
            title = delivery.prompt.lineSequence().firstOrNull().orEmpty().trim().take(48).ifBlank { "自动化任务" },
            startedAt = System.currentTimeMillis(),
        )
        _activeRuns.update { cur -> listOf(entry) + cur.filterNot { it.runId == entry.runId } }
        return try {
            val id = kernel.submit(
                TurnRequest.Send(
                    sessionId = delivery.sessionId,
                    input = listOf(ChatMessagePart.Text(delivery.prompt)),
                    source = if (delivery.manual) RunSource.EXTERNAL else RunSource.SCHEDULE,
                    automationTaskId = delivery.taskId,
                    useFrozenAutomationConfig = delivery.useFrozenConfig,
                ),
                RunId(delivery.runId),
            )
            kernel.awaitRun(id)?.toDeliveryResult()
                ?: AutomationDeliveryResult(AutomationRunStatus.FAILED, "RESULT_UNAVAILABLE")
        } finally {
            _activeRuns.update { cur -> cur.filterNot { it.runId == entry.runId } }
        }
    }

    override fun recoveredResult(runId: String): AutomationDeliveryResult? =
        runtime.kernel.getRun(RunId(runId))?.toDeliveryResult()

    private fun RunRecord.toDeliveryResult(): AutomationDeliveryResult? = when (state) {
        RunState.COMPLETED -> if (resultMessageId == null) {
            AutomationDeliveryResult(AutomationRunStatus.FAILED, "RESULT_UNAVAILABLE")
        } else AutomationDeliveryResult(AutomationRunStatus.COMPLETED, resultMessageId = resultMessageId)
        RunState.SKIPPED -> AutomationDeliveryResult(AutomationRunStatus.SKIPPED, failureCode)
        RunState.FAILED, RunState.INTERRUPTED, RunState.CANCELLED ->
            AutomationDeliveryResult(AutomationRunStatus.FAILED, failureCode ?: state.name)
        RunState.RUNNING, RunState.QUEUED -> null
    }
}
