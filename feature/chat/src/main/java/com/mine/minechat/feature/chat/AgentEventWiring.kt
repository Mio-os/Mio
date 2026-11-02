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

/**
 * 事件喂回接线（T6 / T1.6 收口）：后台作业与子代理终局 → **合并窗口后交内核**。
 *
 * 与 v2 的差别：
 *  - 不再「当前会话可见且空闲才拉起，否则只落 user 行排队」——后者会让非当前会话收到一条
 *    永不生成的 dangling user 消息；现在统一 `kernel.submit(source=JOB|SUBAGENT)`，内核按会话排队，
 *    目标会话无论是否在屏都真实跑一轮；
 *  - 不再复用 UI 发送链路（草稿/乐观气泡/选中态全部无关）。
 *
 * 合并窗口（2s）：同批完成事件合成**一条**消息再投，避免每个子代理各起一轮。
 */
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
