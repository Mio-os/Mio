package com.mine.minechat.core.domain.automation

import com.mine.minechat.core.model.ChatMessage

/** Domain tools attach their transactional effects to the same execution window. */
interface AutomationWindowEffects {
    fun applies(config: com.mine.minechat.core.model.SessionConfig): Boolean
    suspend fun excludedSources(sourceSession: String): Set<String>
    suspend fun sweepExpired(cutoff: Long)
    suspend fun committed(executionSession: String): Boolean

    suspend fun execute(
        executionSession: String, sourceSession: String, assistantId: String, messages: List<ChatMessage>,
        run: suspend () -> AutomationDeliveryResult,
    ): AutomationDeliveryResult
}
