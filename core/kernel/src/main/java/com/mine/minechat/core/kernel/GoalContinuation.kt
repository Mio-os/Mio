package com.mine.minechat.core.kernel

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.Goal
import com.mine.minechat.core.model.RunSource

// 收口自检（#81 T9.4 自 feature:chat 随迁 core:kernel——只依赖 goalFor + submitFn 注入）：
// 一轮结束后检查该会话的 goal，未完成且未超预算则自动开下一轮（submitFn 由宿主接线后赋值）；
// 超预算标 EXHAUSTED；模型收口标 COMPLETED；用户停止不改动 goal（下次还在）。
class GoalContinuation(private val kernel: AgentKernel) {

    // submit 函数：宿主接线后赋值；null = 尚未就绪（不续跑）。
    var submitFn: ((sessionId: String, parts: List<ChatMessagePart>, source: RunSource, context: com.mine.minechat.core.model.RunContext) -> Boolean)? = null

    fun check(sessionId: String) {
        if (sessionId.isBlank() || kernel.isSendHeld(sessionId)) return
        val access = kernel.goalFor(sessionId)
        val goal = access.get(sessionId) ?: return
        if (goal.status != Goal.Status.ACTIVE) return

        val context = access.context(sessionId) ?: return
        val next = goal.turnCount + 1
        if (next > goal.maxTurns) {
            access.compareAndSet(sessionId, goal, goal.copy(status = Goal.Status.EXHAUSTED, turnCount = next))
            return
        }
        val submit = submitFn ?: return
        // 先提交后计数（对齐 DSH attempt reservation 的最小语义）：submit 被拒（空文本/未接线）
        // 不烧预算——静默吞掉一次唤醒还白扣一轮，是用户可直接感知的「goal 莫名其妙少了一轮」。
        val accepted = submit(
            sessionId,
            listOf(ChatMessagePart.Text("[目标继续 $next/${goal.maxTurns}] ${goal.text}")),
            RunSource.GOAL,
            context.continuation(),
        )
        if (accepted) access.compareAndSet(sessionId, goal, goal.copy(turnCount = next))
    }
}
