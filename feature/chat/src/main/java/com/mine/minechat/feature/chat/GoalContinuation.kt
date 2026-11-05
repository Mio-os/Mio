package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.RunSource
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.Goal

// 收口自检：一轮结束后检查该会话的 goal，未完成且未超预算则自动开下一轮（submitFn 由宿主接线后赋值）；
// 超预算标 EXHAUSTED；模型收口标 COMPLETED；用户停止不改动 goal（下次还在）。
internal class GoalContinuation(private val kernel: AgentKernel) {

    // submit 函数：宿主接线后赋值；null = 尚未就绪（不续跑）。
    internal var submitFn: ((sessionId: String, parts: List<ChatMessagePart>, source: RunSource) -> Boolean)? = null

    fun check(sessionId: String) {
        if (sessionId.isBlank()) return
        val access = kernel.goalFor(sessionId)
        val goal = access.get(sessionId) ?: return
        if (goal.status != Goal.Status.ACTIVE) return

        val next = goal.turnCount + 1
        if (next > goal.maxTurns) {
            access.set(sessionId, goal.copy(status = Goal.Status.EXHAUSTED, turnCount = next))
            return
        }
        access.set(sessionId, goal.copy(turnCount = next))
        val submit = submitFn ?: return
        submit(
            sessionId,
            listOf(ChatMessagePart.Text("[目标继续 $next/${goal.maxTurns}] ${goal.text}")),
            RunSource.GOAL,
        )
    }
}
