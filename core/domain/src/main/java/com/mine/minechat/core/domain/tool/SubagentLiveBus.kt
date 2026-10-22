package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 子代理运行中的实时增量（只读页面流式展示用；步末落库后清空）。 */
data class SubagentLive(
    val subagentId: String,
    val text: String = "",
    val reasoning: String = "",
)

/**
 * 子代理实时增量总线（2026-10-22 真继承·流式）：agent_run/agent_send/后台运行三个消费者把
 * `onTextDelta` / `onThinkingDelta` 追加进来，子代理只读页订阅它逐字渲染；每步结束（transcript 落库）后 clear，
 * 避免与落库消息重复。进程级单例、零持久化（进程死即失，落库消息仍完整）。
 */
class SubagentLiveBus {

    private val _live = MutableStateFlow<SubagentLive?>(null)
    val live: StateFlow<SubagentLive?> = _live

    fun appendText(subagentId: String, delta: String) {
        val current = _live.value
        val base = if (current?.subagentId == subagentId) current else SubagentLive(subagentId)
        _live.value = base.copy(text = base.text + delta)
    }

    fun appendReasoning(subagentId: String, delta: String) {
        val current = _live.value
        val base = if (current?.subagentId == subagentId) current else SubagentLive(subagentId)
        _live.value = base.copy(reasoning = base.reasoning + delta)
    }

    fun clear(subagentId: String) {
        if (_live.value?.subagentId == subagentId) _live.value = null
    }
}
