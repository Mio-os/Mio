package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.RequestErrorContext
import com.mine.mio.core.domain.tool.RequestErrorDecision

// 内置瞬态网络重试钩子（P2-1B，priority = 900 垫底）：
// 将 LlmRetryPolicy（429/5xx/网络瞬断指数退避）拆为标准 onRequestError 插卡，
// 外部插件可凭更低 priority 数值优先接管重试或切换备用模型。
class DefaultLlmRetryHook(
    private val config: LlmRetryConfig = LlmRetryConfig(),
) : AgentHook {

    override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision {
        val priorRetries = (context.attempt - 1).coerceAtLeast(0)
        return when (val decision = LlmRetryPolicy.classify(context.error, context.sawContent, priorRetries, config)) {
            is LlmRetryPolicy.Decision.Retry -> RequestErrorDecision.Retry(
                delayMs = decision.delayMs,
                reason = LlmRetryPolicy.reasonOf(context.error),
                consumeTransientAttempt = true,
            )
            LlmRetryPolicy.Decision.Stop -> RequestErrorDecision.Propagate
        }
    }

    companion object {
        const val HOOK_ID = "builtin.llm_retry"
        const val DEFAULT_PRIORITY = 900
    }
}
