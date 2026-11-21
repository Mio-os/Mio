package com.mine.minechat.core.domain.task.agent

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.TokenUsage

// 一次任务代理的产出账目：usage = 全部步 Done 用量求和，服务端不回 = null。
data class TaskAgentResult(
    // 终稿正文（自然收尾轮的全部 TextDelta；空 = 模型未产出）。
    val text: String,
    val usage: TokenUsage?,
    // 实际步数（1 起，≤ maxSteps）。
    val steps: Int,
)

// 任务代理的结局；失败语义归消费者壳裁定（压缩包成异常、沉淀吞成失败行）。
sealed interface TaskAgentOutcome {
    // 自然收尾：模型不再发起工具调用。
    data class Success(val result: TaskAgentResult) : TaskAgentOutcome

    // 步数闸耗尽（回环型未自然收尾）：账本照出，成败由消费者裁定。
    data class StepsExhausted(val result: TaskAgentResult) : TaskAgentOutcome

    // 流层失败事件：reason = 事件原文，前缀/包装归消费者。
    data class Failed(val reason: String) : TaskAgentOutcome
}
