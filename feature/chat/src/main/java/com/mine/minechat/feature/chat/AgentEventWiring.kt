package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// 后台作业的完成通知经 2 秒窗口合并后按会话提交。
internal class AgentEventWiring(
    private val bus: AgentEventBus,
    private val programmatic: ChatProgrammaticTurns,
    private val sessions: com.mine.minechat.core.domain.repository.SessionRepository,
) {
    // E3：消费协程移出主线程（Default）——主线程拥挤（滚动/重组高峰）不再威胁 16 格缓冲
    // （collect 块内零挂起，但调度器饿死时事件照样堆积）；drain 里 kernel.submit 是 synchronized，线程安全。
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pending = mutableMapOf<String, MutableList<AgentEvent>>()
    private var flushJob: Job? = null

    init {
        scope.launch {
            bus.events.collect { event ->
                synchronized(pending) { pending.getOrPut(event.sessionId) { mutableListOf() } += event }
                scheduleFlush()
            }
        }
    }

    private fun scheduleFlush() {
        if (flushJob?.isActive == true) return
        flushJob = scope.launch {
            delay(MERGE_WINDOW_MS)
            flushJob = null
            drain()
        }
    }

    private suspend fun drain() {
        val batch = synchronized(pending) {
            pending.toMap().also { pending.clear() }
        }
        batch.forEach { (sessionId, queued) ->
            val session = sessions.getById(sessionId) ?: return@forEach
            val events = queued.filter { it.workspaceBindingId == null ||
                it.workspaceBindingId == session.config?.workspaceBindingId.orEmpty() }
            if (events.isEmpty()) return@forEach
            var from = 0
            while (from < events.size) {
            val context = events[from].context
            val group = events.drop(from).takeWhile { it.context.compatible(context) }
            from += group.size
            programmatic.submit(
                sessionId = sessionId,
                parts = listOf(ChatMessagePart.Text(merge(group))),
                context = context.continuation(),
                source = RunSource.JOB,
                workspaceBindingId = group.firstNotNullOfOrNull { it.workspaceBindingId },
            )
            }
        }
    }

    private fun merge(events: List<AgentEvent>): String = events.joinToString("\n\n") { it.text }

    companion object {
        const val MERGE_WINDOW_MS = 2_000L
    }
}
