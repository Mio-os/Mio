package com.mine.minechat.core.runtime

import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.domain.tool.BackgroundResultSink
import kotlinx.coroutines.channels.Channel
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class RuntimeBackgroundDelivery(
    runtime: AgentRuntime,
    sessions: SessionRepository,
    scope: CoroutineScope,
) : BackgroundResultSink {
    private val events = Channel<AgentEvent>(capacity = 64)

    override suspend fun submit(event: AgentEvent) = events.send(event)

    private val worker = scope.launch {
        val kernel = runtime.awaitReady()
        for (first in events) {
            delay(2_000)
            val pending = mutableListOf(first)
            while (pending.size < 64) pending += events.tryReceive().getOrNull() ?: break
            for ((id, batch) in pending.groupBy { it.sessionId }) {
                val session = try {
                    sessions.getById(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w("BackgroundDelivery", "读取目标会话失败：$id", e)
                    continue
                } ?: continue
                val active = batch.filter {
                    it.workspaceBindingId == null || it.workspaceBindingId == session.config?.workspaceBindingId.orEmpty()
                }
                var offset = 0
                while (offset < active.size) {
                    val base = active[offset]
                    val group = active.drop(offset).takeWhile {
                        it.workspaceBindingId == base.workspaceBindingId && it.context.compatible(base.context)
                    }
                    offset += group.size
                    try {
                        val request = TurnRequest.Send(
                            sessionId = id,
                            input = listOf(ChatMessagePart.Text(group.joinToString("\n\n") { it.text })),
                            context = base.context.continuation(),
                            source = RunSource.JOB,
                            workspaceBindingId = base.workspaceBindingId,
                        )
                        if (base.workspaceBindingId == null) kernel.submit(request)
                        else if (!kernel.submitWorkspaceEvent(request)) MineLog.w("BackgroundDelivery", "会话改绑，跳过回投：$id")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w("BackgroundDelivery", "回投失败：$id", e)
                    }
                }
            }
        }
    }

    init { worker.invokeOnCompletion { events.close(it) } }
}
