package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.FlowExecution
import com.mine.minechat.core.model.FlowExecutionStatus
import com.mine.minechat.core.model.FlowTaskExecution
import com.mine.minechat.core.model.FlowNodeProgress
import kotlinx.coroutines.flow.Flow

interface FlowExecutionRepository {
    fun observe(sessionId: String): Flow<List<FlowExecution>>
    suspend fun begin(execution: FlowExecution)
    suspend fun node(runId: String, progress: FlowNodeProgress)
    suspend fun task(runId: String, task: FlowTaskExecution)
    suspend fun finish(runId: String, status: FlowExecutionStatus, error: String? = null)
    suspend fun delete(runId: String)
}

fun interface FlowTaskProgress {
    fun observe(taskId: String): Flow<List<com.mine.minechat.core.model.ChatMessagePart>?>
}
