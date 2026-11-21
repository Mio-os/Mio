package com.mine.minechat.core.runtime

import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.automation.AutomationDelivery
import com.mine.minechat.core.domain.automation.AutomationDeliveryResult
import com.mine.minechat.core.domain.automation.AutomationTurnPort
import com.mine.minechat.core.kernel.RunId
import com.mine.minechat.core.kernel.RunRecord
import com.mine.minechat.core.kernel.RunState
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource

class RuntimeAutomationTurns(private val runtime: AgentRuntime) : AutomationTurnPort {
    override suspend fun submit(delivery: AutomationDelivery): AutomationDeliveryResult {
        val kernel = runtime.awaitReady()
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
        return kernel.awaitRun(id)?.toDeliveryResult()
            ?: AutomationDeliveryResult(AutomationRunStatus.FAILED, "RESULT_UNAVAILABLE")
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
