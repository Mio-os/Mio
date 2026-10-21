package com.mine.minechat.core.domain.task.agent

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.TokenUsage

/**
 * 一次任务代理的产出账目。**usage 必选件（方案 D4）**：全部步 [ChatStreamEvent.Done] 的
 * token 用量求和（多步回环 = 整个 agent 的账，不是末轮的账）；服务端不回 = null。
 * 变更/删除文件追踪**不在 runner 出账**——「已写入 名（version）」是各工具回文本的私有约定，
 * 消费者经 [TaskAgentSpec.onProgress] 拿结果原文自解（D1 薄约束）。
 */
data class TaskAgentResult(
    /** 终稿正文（自然收尾轮的全部 TextDelta；空 = 模型未产出，语义归消费者裁定）。 */
    val text: String,
    val usage: TokenUsage?,
    /** 实际步数（1 起，≤ maxSteps）。 */
    val steps: Int,
)

/**
 * 任务代理的结局。**失败语义归消费者壳裁定（方案 D5）**——runner 只报告发生了什么：
 * 压缩把 [Failed] 包成异常走「部分失败即整体失败」；沉淀把一切失败吞成失败 run 行
 * （含取消，现状口径）；[StepsExhausted] 沉淀按成功收尾记进度、别的消费者可按失败。
 */
sealed interface TaskAgentOutcome {
    /** 自然收尾：模型不再发起工具调用。[TaskAgentResult.text] 可能为空——空白产出语义归消费者。 */
    data class Success(val result: TaskAgentResult) : TaskAgentOutcome

    /** 步数闸耗尽（回环型未自然收尾）：账本照出（usage / 步数），成败由消费者裁定。 */
    data class StepsExhausted(val result: TaskAgentResult) : TaskAgentOutcome

    /** 流层失败事件：[reason] = 事件原文，前缀/包装归消费者（压缩加「模型名：」前缀先例）。 */
    data class Failed(val reason: String) : TaskAgentOutcome
}
