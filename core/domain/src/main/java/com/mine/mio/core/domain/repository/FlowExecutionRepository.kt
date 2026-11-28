package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.FlowExecution
import com.mine.mio.core.model.FlowExecutionStatus
import com.mine.mio.core.model.FlowTaskExecution
import com.mine.mio.core.model.FlowNodeProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

interface FlowExecutionRepository {
    fun observe(sessionId: String): Flow<List<FlowExecution>>
    suspend fun begin(execution: FlowExecution)
    suspend fun node(runId: String, progress: FlowNodeProgress)
    suspend fun task(runId: String, task: FlowTaskExecution)
    suspend fun finish(runId: String, status: FlowExecutionStatus, error: String? = null)
    suspend fun delete(runId: String)
}

interface FlowTaskProgress {
    fun observe(taskId: String): Flow<List<com.mine.mio.core.model.ChatMessagePart>?>
    fun observeAwaiting(taskId: String): Flow<Boolean> = flowOf(false)
}
