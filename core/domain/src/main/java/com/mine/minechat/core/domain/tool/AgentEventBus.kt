package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** 后台事件（T6 事件喂回）：jobId / 所属会话 / 类型 / 一句话摘要 / 生产者。 */
data class AgentEvent(
    val jobId: String,
    val sessionId: String,
    val kind: Kind,
    val text: String,
    /** 生产者（T1.6）：子代理终局 = SUBAGENT，后台作业 = BACKGROUND；决定 kernel 的 RunSource。 */
    val source: Source = Source.BACKGROUND,
) {
    enum class Kind { FINISHED, FAILED }
    enum class Source { BACKGROUND, SUBAGENT }
}

/**
 * 后台事件总线（T6 事件喂回 v2，进程级）：后台作业/子代理收尾时投事件。
 *
 * T1.6 起消费方不再伪造成「用户发送」：`AgentEventWiring` 合并窗口后走
 * `ChatProgrammaticTurns.submit(sessionId, text, RunSource)`，由内核排队执行。
 */
class AgentEventBus {

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<AgentEvent> = _events

    /** 非挂起投递（后台协程收尾路径；容量满静默丢 = 事件不是真相，子代理面板/文件仍是）。 */
    fun emit(event: AgentEvent) {
        _events.tryEmit(event)
    }
}
