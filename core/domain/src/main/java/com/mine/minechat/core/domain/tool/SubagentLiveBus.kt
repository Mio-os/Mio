package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// 子代理运行中的实时态：已收尾步骤块 + 进行中的思考/正文增量缓冲 + 执行中工具行，供子代理页实时渲染。
data class SubagentLive(
    val subagentId: String,
    val parts: List<ChatMessagePart> = emptyList(),
    val reasoning: String = "",
    val text: String = "",
    val reasoningStartedAt: Long? = null,
    val runningTool: ChatMessagePart.Tool? = null,
)

// 子代理实时总线：按 subagentId 分槽的实时流 + 运行中 id 集，供子代理页/面板消费；进程级单例、零持久化。
class SubagentLiveBus {

    private val _live = MutableStateFlow<Map<String, SubagentLive>>(emptyMap())
    val live: StateFlow<Map<String, SubagentLive>> = _live

    private val _runningIds = MutableStateFlow<Set<String>>(emptySet())
    val runningIds: StateFlow<Set<String>> = _runningIds

    private fun update(subagentId: String, block: (SubagentLive) -> SubagentLive) {
        _live.value = _live.value + (
            subagentId to block(_live.value[subagentId] ?: SubagentLive(subagentId))
        )
    }

    fun appendText(subagentId: String, delta: String) = update(subagentId) {
        it.copy(text = it.text + delta)
    }

    // 思考增量：首 delta 顺带记段起点，供子代理页计时行。
    fun appendReasoning(subagentId: String, delta: String) = update(subagentId) {
        it.copy(
            reasoning = it.reasoning + delta,
            reasoningStartedAt = it.reasoningStartedAt ?: System.currentTimeMillis(),
        )
    }

    // 进行中工具行：起跑即显「执行中」，结果落地原位转完成。
    fun pushRunningTool(subagentId: String, tool: ChatMessagePart.Tool) = update(subagentId) {
        it.copy(runningTool = tool)
    }

    // 步边界：已收尾块整批替换，增量缓冲清零成块。
    fun pushSteps(subagentId: String, parts: List<ChatMessagePart>) = update(subagentId) {
        SubagentLive(subagentId = subagentId, parts = parts)
    }

    fun clear(subagentId: String) {
        _live.value = _live.value - subagentId
    }

    fun markRunning(subagentId: String) {
        _runningIds.value = _runningIds.value + subagentId
    }

    fun markEnded(subagentId: String) {
        _runningIds.value = _runningIds.value - subagentId
        clear(subagentId)
    }
}