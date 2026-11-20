package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.flow.Flow

data class PendingMessage(
    val id: String,
    val preview: String,
    val kind: Kind,
    val source: com.mine.minechat.core.model.RunSource,
    val parts: List<ChatMessagePart>?,
    val message: com.mine.minechat.core.model.PromptMessage,
) {
    enum class Kind { TURN, STEER, RECEIPT }
}

interface AgentCommands {
    suspend fun submitExternal(sessionId: String, parts: List<ChatMessagePart>): String
    suspend fun submitCard(sessionId: String, text: String)
    suspend fun cancelRun(runId: String): Boolean
    suspend fun cancelSession(sessionId: String): Boolean
    fun stopSession(sessionId: String)
    /** 核对用户看到的当前 run，受理后在它退出时单独发送选中的待发。 */
    fun stopAndSendPending(sessionId: String, expectedRunId: String, pendingId: String): Boolean
    fun held(sessionId: String): Boolean
    fun busy(sessionId: String): Boolean
    suspend fun regenerate(sessionId: String, messageId: String, replyId: String): String?
    suspend fun edit(sessionId: String, messageId: String, text: String)
    suspend fun deleteMessage(sessionId: String, messageId: String)
    suspend fun selectVersion(sessionId: String, versionId: String)
    suspend fun chooseModel(sessionId: String?, assistantId: String, modelId: String)
    suspend fun compress(sessionId: String): BudgetOutcome?
    fun pending(sessionId: String): Flow<List<PendingMessage>>
    suspend fun enqueue(sessionId: String, parts: List<ChatMessagePart>): Boolean
    fun promote(sessionId: String, id: String): Boolean
    fun removePending(sessionId: String, id: String): Boolean
    fun takePending(sessionId: String, id: String): List<ChatMessagePart>?
}
