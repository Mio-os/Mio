package com.mine.mio.core.domain.session

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.RunSource

data class AgentRunView(
    val runId: String,
    val sessionId: String,
    val source: RunSource,
    val state: State,
    val resultMessageId: String?,
    val failureCode: String?,
    val startedAt: Long = 0L,
) {
    enum class State { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED, INTERRUPTED, SKIPPED }
}

interface AgentQueries {
    suspend fun run(runId: String): AgentRunView?
    suspend fun awaitRun(runId: String): AgentRunView?
    suspend fun runs(): List<AgentRunView> = emptyList()
    suspend fun timeline(sessionId: String): List<ChatMessage>
}
