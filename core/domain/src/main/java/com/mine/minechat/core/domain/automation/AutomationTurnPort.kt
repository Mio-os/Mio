package com.mine.minechat.core.domain.automation

import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask

data class AutomationDelivery(
    val runId: String,
    val taskId: String,
    val sessionId: String,
    val prompt: String,
    val useFrozenConfig: Boolean,
    val materials: List<com.mine.minechat.core.model.ChatMessagePart> = emptyList(),
)

data class AutomationDeliveryResult(val status: AutomationRunStatus, val reason: String? = null)

interface AutomationResultNotices {
    val updatedSessions: kotlinx.coroutines.flow.Flow<String>
}

interface AutomationTurnPort {
    suspend fun submit(delivery: AutomationDelivery): AutomationDeliveryResult
    fun recoveredResult(runId: String): AutomationDeliveryResult?
}

sealed interface AutomationDeliveryClaim {
    data class Scheduled(val nextFireAt: Long?, val firedAt: Long) : AutomationDeliveryClaim
    data class Window(val sessionId: String, val eligibleUsers: List<String>, val threshold: Int) : AutomationDeliveryClaim
    data class Rounds(val sessionId: String, val turns: List<Long>, val threshold: Int) : AutomationDeliveryClaim
}

data class AutomationWindowState(val claimed: Set<String> = emptySet(), val consumed: Set<String> = emptySet())

interface AutomationDeliveryLedger {
    suspend fun window(taskId: String, sessionId: String): AutomationWindowState = AutomationWindowState()
    suspend fun begin(task: AutomationTask, claim: AutomationDeliveryClaim?, runs: List<AutomationRun>): List<Long>
    suspend fun setTarget(id: Long, sessionId: String)
    suspend fun finish(run: AutomationRun)
    suspend fun unfinished(): List<AutomationRun>
}
