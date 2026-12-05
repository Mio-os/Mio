package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.RequestErrorContext
import com.mine.mio.core.domain.tool.RequestErrorDecision
import com.mine.mio.core.domain.toolloop.ToolLoopBudget
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate

// 内置上下文溢出恢复钩子（P2-1B，priority = 800）：
// 单回合最多触发一次，命中模型上下文超限且零输出时自动清旧+前缀压缩并返回 rewrittenMessages 重试（不扣瞬态次数）。
internal class OverflowRecoveryHook(
    private val compactor: ToolLoopCompactor,
    private val assistant: Assistant,
    private val resolveTurn: suspend () -> ResolvedTurn,
) : AgentHook {

    private var triggered = false

    fun reset() {
        triggered = false
    }

    override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision {
        if (triggered || context.sawContent || !ToolLoopBudget.isContextOverflow(context.error.message)) {
            return RequestErrorDecision.Propagate
        }
        triggered = true
        if (ProbeGate.agentDebugOn) MineLog.w("Mio", "[工具循环预算] step=${context.step} 上下文超限 → 清旧+压缩后重试一次")
        val cur = resolveTurn()
        val tailStart = (context.messages.size - context.keepTailMessages).coerceAtLeast(0)
        val recovered = compactor.recoverFromOverflow(
            messages = context.messages.subList(0, tailStart).toMutableList(),
            assistant = assistant,
            sessionConfig = AgentConfigResolver.sessionSnapshot(cur.sessionConfig, assistant),
            chatModelId = cur.model.id,
            windowTokens = cur.windowTokens,
            toolDefinitions = cur.toolDefinitions,
        )
        if (context.keepTailMessages > 0 && tailStart < context.messages.size) {
            recovered.addAll(context.messages.subList(tailStart, context.messages.size))
        }
        return RequestErrorDecision.Retry(
            delayMs = 0L,
            reason = "context-overflow-recovery",
            rewrittenMessages = recovered,
            consumeTransientAttempt = false,
        )
    }

    companion object {
        const val HOOK_ID = "builtin.overflow_recovery"
        const val DEFAULT_PRIORITY = 800
    }
}
