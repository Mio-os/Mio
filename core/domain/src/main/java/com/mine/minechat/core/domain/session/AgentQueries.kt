package com.mine.minechat.core.domain.session

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.RunSource

data class AgentRunView(
    val runId: String,
    val sessionId: String,
    val source: RunSource,
    val state: State,
    val resultMessageId: String?,
    val failureCode: String?,
) {
    enum class State { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED, INTERRUPTED, SKIPPED }
}

interface AgentQueries {
    suspend fun run(runId: String): AgentRunView?
    suspend fun awaitRun(runId: String): AgentRunView?
    suspend fun timeline(sessionId: String): List<ChatMessage>
}
