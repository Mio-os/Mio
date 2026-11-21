package com.mine.minechat.core.memory.consolidate

import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

internal class MemoryTurnDispatcher(private val turns: Lazy<SessionTurnService>) {
    suspend fun run(sessionId: String, modelId: String, task: String): SessionTurnResult {
        val done = CompletableDeferred<SessionTurnResult>()
        check(turns.value.start(SessionTurnRequest(sessionId = sessionId,
            input = listOf(ChatMessagePart.Text(task)), modelId = modelId, source = RunSource.MEMORY,
            onFinished = { done.complete(it) }))) { "生成服务未接受本次整理" }
        return try { done.await() } catch (e: CancellationException) {
            turns.value.cancel(sessionId)
            throw e
        }
    }
}
