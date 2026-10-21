package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.model.ChatMessagePart
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 事件喂回接线（T6 事件喂回 v2，进程级单例）——对齐 DSH 语义：
 *  - 子代理/后台完成事件先进**按会话的待投队列**（合并窗口 2s，同批按完成顺序合并成一条通知）；
 *  - 目标会话**空闲**（当前轮已结束、无在飞生成、草稿空）→ 一次性 drain 成**一条 user 通知**并拉起一轮；
 *  - 忙（思考/流式中）**不打断**，事件留在队列，等会话空闲时再 drain（=「循环结束后一起插入」）；
 *  - 非当前会话的事件 → 落该会话的 user 消息持久排队（打开即可见）。
 * 只走显式消息，零协议改动；队列只在内存（进程死即失，DSH 同款无持久父邮箱）。
 */
internal class AgentEventWiring(
    private val host: ChatGenerationHost,
    private val bus: AgentEventBus,
    private val messages: MessageRepository,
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
        scope.launch {
            host.uiState.collect { state -> drain(state) }
        }
    }

    /** 合并窗口：2s 内到达的同批事件一起投。 */
    private fun scheduleFlush() {
        if (flushJob?.isActive == true) return
        flushJob = scope.launch {
            delay(MERGE_WINDOW_MS)
            flushJob = null
            drain(host.uiState.value)
        }
    }

    private fun drain(state: ChatUiState) {
        val current = state.sessionId
        val busy = state.generating || state.awaitingFirstToken
        val currentEvents = synchronized(pending) { pending[current]?.toList() }.orEmpty()
        if (currentEvents.isNotEmpty() && !busy && state.draft.isBlank()) {
            synchronized(pending) { pending.remove(current) }
            host.onDraftChange(merge(currentEvents))
            host.onSendClick()
        }
        // 非当前会话：落库排队（下次打开可见；不打断任何生成）
        val others = synchronized(pending) {
            pending.keys.filter { it != current }.associateWith { key -> pending.remove(key)!!.toList() }
        }
        others.forEach { (sessionId, events) ->
            scope.launch {
                runCatching {
                    val tail = messages.getTimeline(sessionId).messages.lastOrNull()?.id
                    messages.appendUser(
                        sessionId = sessionId,
                        id = "event-" + UUID.randomUUID().toString().take(8),
                        parts = listOf(ChatMessagePart.Text(merge(events))),
                        parentId = tail,
                    )
                }
            }
        }
    }

    private fun merge(events: List<AgentEvent>): String = events.joinToString("\n\n") { it.text }

    companion object {
        const val MERGE_WINDOW_MS = 2_000L
    }
}
