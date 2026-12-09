package com.mine.mio.core.domain.session

import com.mine.mio.core.domain.task.SkipReason
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage

// 上下文压缩决策口（服务化方案 T9.2）：判定 + 执行一轮摘要压缩，
// 供内核管线（UserTurnPreparation / SendTurnPipeline）与 UI（「立即压缩」/ /compact）共用；
// 门禁收口于 CompressionPlanner.decide；绝不抛（取消除外），失败以 BudgetOutcome.Failed 返回，
// 触顶自动压缩失败时由调用方报错中止发送（不再拿超限原链强发）。
interface ContextBudget {
    // chain = 发送瞬间快照的完整链（含已折叠老行）；pendingInput = 本轮待发文本（预算加数）；
    // onStatus = 前台状态回调（进入同步压缩时传「正在压缩上下文…」，结束时传 null）。
    suspend fun fold(
        assistant: Assistant,
        sessionId: String,
        chain: List<ChatMessage>,
        trigger: Trigger,
        pendingInput: String,
        onStatus: ((String?) -> Unit)? = null,
    ): BudgetOutcome
}

// 压缩落点：Compressed = 摘要已落库并接回缝上的新链；Skipped = 未越线或无可折内容；Failed = 压缩失败。
sealed class BudgetOutcome {
    // foldedCount = 折叠区真消息条数（不含被吸收的上一条摘要行；提示文案用）。
    // injectedContexts = 会话 COMPACT 钩子返回的上下文片段，由调用方投影进本轮首步提示词。
    data class Compressed(
        val chain: List<ChatMessage>,
        val foldedCount: Int,
        val injectedContexts: List<String> = emptyList(),
    ) : BudgetOutcome()

    // reason = null 表示静默不压（会话行不在等边缘态）；非 null = decide 门禁原因（手动档回音用）。
    data class Skipped(val reason: SkipReason?) : BudgetOutcome()

    // 执行失败（引擎 / 落库门卫 / 接缝不匹配）：reason = 可读失败文本（空由消费方兜底「压缩失败」）。
    data class Failed(val reason: String?) : BudgetOutcome()
}
