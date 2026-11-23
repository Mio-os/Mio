package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundEventObserver
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class RuntimeBackgroundDelivery(
    runtime: AgentRuntime,
    sessions: SessionRepository,
    private val scope: CoroutineScope,
    private val observers: List<BackgroundEventObserver> = emptyList(),
) : BackgroundResultSink {
    private val events = Channel<AgentEvent>(capacity = 64)

    override suspend fun submit(event: AgentEvent) {
        // 旁路多播：无论 notify 真假，观察者（如自动化 JOB_FINISHED 总线）都可感知终态。
        for (observer in observers) {
            scope.launch {
                try {
                    observer.onEvent(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w("BackgroundDelivery", "终态旁路观察者处理失败：${event.jobId}", e)
                }
            }
        }
        // notify=false 或无目标会话：静默结束，不唤醒内核。
        if (!event.notify || event.sessionId.isBlank()) return
        events.send(event)
    }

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
