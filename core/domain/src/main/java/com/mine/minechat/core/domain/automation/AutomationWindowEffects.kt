package com.mine.minechat.core.domain.automation

import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.ChatMessage

/** Domain tools attach their transactional effects to the same execution window. */
interface AutomationWindowEffects {
    fun applies(config: com.mine.minechat.core.model.SessionConfig): Boolean
    suspend fun excludedSources(sourceSession: String): Set<String>
    suspend fun committed(executionSession: String, inputs: List<String>): Boolean

    suspend fun execute(
        executionSession: String, sourceSession: String, assistantId: String, messages: List<ChatMessage>,
        requireRead: Boolean, run: suspend () -> AutomationDeliveryResult,
    ): AutomationDeliveryResult
}
