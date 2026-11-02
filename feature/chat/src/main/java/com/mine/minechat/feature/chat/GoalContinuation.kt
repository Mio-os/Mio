package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.TurnJob

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.RunSource
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.Goal

/**
 * P5：收口自检——一轮结束后检查该会话的 goal，未完成则自动开下一轮。
 *
 * `submitFn` 由宿主在 `programmaticTurns` 就绪后赋值（破构造环：launcher 先建、programmatic 后建）。
 *
 * 预算闸：`turnCount + 1 > maxTurns` ⇒ 标 EXHAUSTED，不再续跑。
 * 模型收口 ⇒ `goal_complete` 工具标 COMPLETED；用户停止 ⇒ 内核 cancel（goal 不动，下次还在）。
 */
internal class GoalContinuation(private val kernel: AgentKernel<TurnJob>) {

    /** submit 函数：宿主接线后赋值；null = 尚未就绪（不续跑）。 */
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
