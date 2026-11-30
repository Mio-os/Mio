package com.mine.mio.core.kernel

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.session.SessionTurnResult
import com.mine.mio.core.domain.session.SubagentSettlement
import com.mine.mio.core.domain.tool.AgentEvent

// 子执行无论何种终态均结算一次必需回执，父 run 的唤醒与子执行回调使用同一结果。
internal suspend fun settleRequiredChild(
    request: TurnRequest,
    state: RunState,
    cause: Throwable?,
    childResult: SessionTurnResult?,
    failureMessage: String?,
    executionId: String,
    post: (AgentEvent, String) -> Unit,
) {
    val spec = (request as? TurnRequest.Subagent)?.spec ?: return
    val parent = spec.requiredParentSessionId ?: return
    val produced = childResult ?: SessionTurnResult(null, emptyList(), null, SessionTurnResult.Status.FAILED,
        error = failureMessage ?: cause?.message ?: "未取得子执行结果。")
    val result = when (state) {
        RunState.CANCELLED -> produced.copy(status = SessionTurnResult.Status.ABORTED, error = null)
        RunState.COMPLETED -> produced
        else -> produced.copy(status = SessionTurnResult.Status.FAILED, error = failureMessage ?: produced.error)
    }
    try {
        val event = SubagentSettlement.event(spec.sessionId, parent, result)
        post(event.copy(context = spec.parentContinuation.continuation()), executionId)
    } finally {
        spec.onFinished(result)
    }
}
