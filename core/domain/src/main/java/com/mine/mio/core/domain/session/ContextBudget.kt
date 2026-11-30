package com.mine.mio.core.domain.session

import com.mine.mio.core.domain.task.SkipReason
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage

// 上下文压缩决策口（服务化方案 T9.2，design/功能/Agent内核/服务化方案.md）：判定 + 执行一轮压缩，
// 供内核管线（T9.3 SendPipeline）与 UI（发送前钩子 / 「立即压缩」）共用；门禁全在 CompressionPlanner.decide。
// 铁律：绝不抛（取消除外）；Skip/失败 ⇒ 调用方原链照发，绝不阻塞发送。
interface ContextBudget {
    // chain = 发送瞬间快照的完整链（含已折叠老行）；pendingInput = 本轮待发文本（预算加数）。
    suspend fun fold(
        assistant: Assistant,
        sessionId: String,
        chain: List<ChatMessage>,
        trigger: Trigger,
        pendingInput: String,
    ): BudgetOutcome
}

// 压缩落点：Compressed = 摘要已落库并接回缝上的新链；其余 = 本轮不压（原链照用）。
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
