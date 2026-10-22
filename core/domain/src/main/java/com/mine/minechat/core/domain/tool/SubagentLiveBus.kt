package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 子代理运行中的实时态（流式展示用；真会话化 2026-10-22）：
 *  - [parts]：已收尾的步骤块（思考/工具/正文——与最终落库 parts 同构，步边界同步增长）；
 *  - [reasoning]/[text]：进行中的增量缓冲（尚未成块）；
 *  - [reasoningStartedAt]：本段思考首 delta 时间（子代理页计时行用；随缓冲清零）；
 *  - [runningTool]：执行中的工具行（工具起跑即显「执行中」、结果落地转完成，步边界由快照真 part 接管）。
 */
data class SubagentLive(
    val subagentId: String,
    val parts: List<ChatMessagePart> = emptyList(),
    val reasoning: String = "",
    val text: String = "",
    val reasoningStartedAt: Long? = null,
    val runningTool: ChatMessagePart.Tool? = null,
)

/**
 * 子代理实时总线（流式修复 2026-10-22）：
 *  - [live]：**按 subagentId 分槽**的 Map——并发子代理各流各的，互不抢占（旧单槽会在 B 抢占时闪没 A）；
 *  - [runningIds]：全部运行中子代理 id 集（agent_send 拒并发 + 面板状态行用）；
 *  - 步边界 = [pushSteps]（推送已收尾块 + 增量缓冲清零成块——**不清槽**，连续生长）；
 *    收尾 = [markEnded]（清槽 + 退出运行集，落库行原位接管）。
 * 进程级单例、零持久化（进程死即失；会话与消息在主库照常留存）。
 */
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

    /** 思考增量：首 delta 顺带记段起点（子代理页计时行：ReasoningStep 的 createdAt 同源）。 */
    fun appendReasoning(subagentId: String, delta: String) = update(subagentId) {
        it.copy(
            reasoning = it.reasoning + delta,
            reasoningStartedAt = it.reasoningStartedAt ?: System.currentTimeMillis(),
        )
    }

    /**
     * 进行中工具行（修三 2026-10-22）：工具起跑 → running=true 即显；结果落地 → running=false 带内容原位转完成。
     * 步边界 [pushSteps] 快照替换后由真 Tool part 接管（同内容无缝）；运行态被清时随 [clear] 消失。
     */
    fun pushRunningTool(subagentId: String, tool: ChatMessagePart.Tool) = update(subagentId) {
        it.copy(runningTool = tool)
    }

    /** 步边界：已收尾块整批替换（= builder 快照），增量缓冲清零（原内容已成块进 parts）——连续生长不清槽。 */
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
