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
    val manual: Boolean = false,
)

data class AutomationDeliveryResult(val status: AutomationRunStatus, val reason: String? = null, val resultMessageId: String? = null)

interface AutomationResultNotices {
    val updatedSessions: kotlinx.coroutines.flow.Flow<String>
}

fun interface ManualAutomation {
    suspend fun start(taskId: String, sessionId: String): String
}

interface AutomationTurnPort {
    suspend fun submit(delivery: AutomationDelivery): AutomationDeliveryResult
    fun recoveredResult(runId: String): AutomationDeliveryResult?
}

sealed interface AutomationDeliveryClaim {
    data class Manual(val id: String) : AutomationDeliveryClaim
    data class Scheduled(val nextFireAt: Long?, val firedAt: Long) : AutomationDeliveryClaim
    data class Window(val sessionId: String, val eligibleUsers: List<String>, val threshold: Int) : AutomationDeliveryClaim
}

interface AutomationDeliveryLedger {
    suspend fun claimedUsers(taskId: String, sessionId: String): Set<String> = emptySet()
    suspend fun begin(task: AutomationTask, claim: AutomationDeliveryClaim?, run: AutomationRun): Long?
    suspend fun setTarget(id: Long, sessionId: String)
    suspend fun finish(run: AutomationRun)
    suspend fun unfinished(): List<AutomationRun>
}
