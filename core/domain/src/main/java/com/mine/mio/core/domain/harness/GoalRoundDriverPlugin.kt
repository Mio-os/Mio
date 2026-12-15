package com.mine.mio.core.domain.harness

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.Goal

// Goal 续跑驱动器配置：支持经 HarnessManifest.withConfig(GOAL_CONTINUATION, ...) 定制续跑提示模板。
data class GoalRoundDriverConfig(
    val formatPrompt: (nextTurn: Int, maxTurns: Int, goalText: String) -> String = DEFAULT_FORMATTER,
) {
    companion object {
        val DEFAULT_FORMATTER: (Int, Int, String) -> String = { next, max, text ->
            if (max <= 0) "[目标继续 第 $next 轮] $text" else "[目标继续 $next/$max] $text"
        }
    }
}

// 声明式 Goal 续跑插件：通过 HarnessServiceRegistry 等待 GOAL_HOST 就绪后订阅 CONVERSATION_COMPLETED，
// 零可变 var 接线，支持按 HarnessManifest 启停或替换续跑模板。
class GoalRoundDriverPlugin(
    override val id: String = PLUGIN_ID,
) : HarnessPlugin<GoalRoundDriverConfig> {
    override val requires: List<ServiceKey<*>> = listOf(HarnessServiceKeys.GOAL_HOST)
    override val defaultConfig: GoalRoundDriverConfig = GoalRoundDriverConfig()

    override fun apply(ctx: HarnessContext, config: GoalRoundDriverConfig) {
        val host = ctx.requireService(HarnessServiceKeys.GOAL_HOST)
        ctx.on(HarnessEvents.CONVERSATION_COMPLETED, priority = 50) { event ->
            if (!event.capabilities.allowGoalContinuation) return@on
            checkAndAdvance(host, event.sessionId, config)
        }
    }

    companion object {
        const val PLUGIN_ID = "builtin.goal_continuation"

        fun checkAndAdvance(
            host: GoalContinuationHost,
            sessionId: String,
            config: GoalRoundDriverConfig = GoalRoundDriverConfig(),
        ) {
            if (sessionId.isBlank() || host.isSendHeld(sessionId)) return
            val access = host.goalFor(sessionId)
            val goal = access.get(sessionId) ?: return
            if (goal.status != Goal.Status.ACTIVE) return

            val context = access.context(sessionId) ?: return
            val next = goal.turnCount + 1
            if (goal.maxTurns > 0 && next > goal.maxTurns) {
                access.compareAndSet(sessionId, goal, goal.copy(status = Goal.Status.EXHAUSTED, turnCount = next))
                return
            }
            val accepted = host.submitGoalTurn(
                sessionId,
                listOf(ChatMessagePart.Text(config.formatPrompt(next, goal.maxTurns, goal.text))),
                context.continuation(),
            )
            if (accepted) access.compareAndSet(sessionId, goal, goal.copy(turnCount = next))
        }
    }
}
