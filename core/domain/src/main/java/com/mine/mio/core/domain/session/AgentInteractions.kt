package com.mine.mio.core.domain.session

import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import kotlinx.coroutines.flow.Flow

interface AgentInteractions {
    /** The trusted host holds the returned registration for the lifetime of its interaction client. */
    suspend fun attach(sessionId: String): InteractionClient?
}

interface InteractionClient : AutoCloseable {
    val rootSessionId: String
    val questions: Flow<List<PendingQuestion>>
    val approvals: Flow<List<ToolApprovalRequest>>
    fun answer(questionId: String, value: String)
    fun resolveApproval(requestId: String, allow: Boolean, rememberPattern: String? = null)
}
