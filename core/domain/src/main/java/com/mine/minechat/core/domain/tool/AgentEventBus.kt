package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

// 后台事件（jobId / 会话 / 类型 / 摘要 / 生产者）。
data class AgentEvent(
    val jobId: String,
    val sessionId: String,
    val kind: Kind,
    val text: String,
    // 生产者：子代理终局 = SUBAGENT，后台作业 = BACKGROUND；决定 kernel 的 RunSource。
    val source: Source = Source.BACKGROUND,
    val workspaceBindingId: String? = null,
    val context: com.mine.minechat.core.model.RunContext = com.mine.minechat.core.model.RunContext(),
) {
    enum class Kind { FINISHED, FAILED }
    enum class Source { BACKGROUND, SUBAGENT }
}

// 进程级后台事件总线：后台作业/子代理收尾时投事件，供消费方以程序化回合喂回内核。
class AgentEventBus {

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<AgentEvent> = _events

    // 非挂起投递；容量满静默丢（事件非真相，子代理面板/文件仍是）。
    fun emit(event: AgentEvent) {
        _events.tryEmit(event)
    }
}
