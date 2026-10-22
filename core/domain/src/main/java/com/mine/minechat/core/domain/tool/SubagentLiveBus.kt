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
 * 子代理实时总线（真会话化 2026-10-22）：
 *  - [live]：当前流式增量（页面逐字渲染；步末落库后 clear）——单槽：同时只展示最近一个在飞子代理；
 *  - [runningIds]：**全部**运行中子代理的 id 集（agent_send 拒并发 + 面板状态行用）。
 * 进程级单例、零持久化（进程死即失；会话与消息在主库照常留存）。
 */
class SubagentLiveBus {

    private val _live = MutableStateFlow<SubagentLive?>(null)
    val live: StateFlow<SubagentLive?> = _live

    private val _runningIds = MutableStateFlow<Set<String>>(emptySet())
    val runningIds: StateFlow<Set<String>> = _runningIds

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

    fun markRunning(subagentId: String) {
        _runningIds.value = _runningIds.value + subagentId
    }

    fun markEnded(subagentId: String) {
        _runningIds.value = _runningIds.value - subagentId
        clear(subagentId)
    }
}
