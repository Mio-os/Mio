package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** 后台事件（T6 事件喂回）：jobId / 所属会话 / 类型 / 一句话摘要。 */
data class AgentEvent(
    val jobId: String,
    val sessionId: String,
    val kind: Kind,
    val text: String,
) {
    enum class Kind { FINISHED, FAILED }
}

/**
 * 后台事件总线（T6 事件喂回 v2，进程级）：后台作业/子代理收尾时投事件，
 * ChatGenerationHost 消费——目标会话可见且空闲 → 以显式用户消息拉起一轮；不可见 → 先落消息排队。
 * 只走显式消息（不动协议/不隐式注入 prompt）；每轮节流由消费方控制。
 */
class AgentEventBus {

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<AgentEvent> = _events

    /** 非挂起投递（后台协程收尾路径；容量满静默丢 = 事件不是真相，子代理面板/文件仍是）。 */
    fun emit(event: AgentEvent) {
        _events.tryEmit(event)
    }
}
