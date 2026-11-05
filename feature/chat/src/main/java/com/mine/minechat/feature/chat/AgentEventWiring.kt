package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.kernel.RunSource
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// 事件喂回接线：后台作业与子代理终局事件经 2s 合并窗口合成一条消息，统一 kernel.submit 交内核按会话排队。
internal class AgentEventWiring(
    private val bus: AgentEventBus,
    private val programmatic: ChatProgrammaticTurns,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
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

    private fun drain() {
        val batch = synchronized(pending) {
            pending.toMap().also { pending.clear() }
        }
        batch.forEach { (sessionId, events) ->
            // 同批只要有子代理报告就按 SUBAGENT 归因（子代理是更具体的唤醒源）
            val source = if (events.any { it.source == AgentEvent.Source.SUBAGENT }) {
                RunSource.SUBAGENT
            } else {
                RunSource.JOB
            }
            programmatic.submit(
                sessionId = sessionId,
                parts = listOf(ChatMessagePart.Text(merge(events))),
                source = source,
            )
        }
    }

    private fun merge(events: List<AgentEvent>): String = events.joinToString("\n\n") { it.text }

    companion object {
        const val MERGE_WINDOW_MS = 2_000L
    }
}
