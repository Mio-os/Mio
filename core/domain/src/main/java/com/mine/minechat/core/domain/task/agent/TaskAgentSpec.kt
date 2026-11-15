package com.mine.minechat.core.domain.task.agent

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.GenerationStatsCollector
import kotlinx.serialization.json.JsonObject

// 一次任务代理的声明：消费者拼好一切再进来，runner 对 Spec 零加工
data class TaskAgentSpec(
    // 种子消息（system + user，消费者拼好）
    val seed: List<PromptMessage>,
    // 请求用模型名（wire id，消费者已解析）
    val wireModelId: String,
    // 已解析的服务商
    val provider: Provider,
    // 本任务可用工具集；空 = 单发（ToolCalls 事件被忽略）
    val tools: List<Tool> = emptyList(),
    // 步数闸：1 = 单发，回环型由消费者给
    val maxSteps: Int = 1,
    // 过程可见态回调：步始 + 每次工具结果各发一枚，纯内存零落盘
    val onProgress: ((TaskAgentProgress) -> Unit)? = null,
    // 每次请求前回调完整历史快照（suspend，供消费方增量持久化）
    val onHistory: (suspend (List<PromptMessage>) -> Unit)? = null,
    // 正文增量；null = 不需要
    val onTextDelta: ((String) -> Unit)? = null,
    // 思考增量（模型 reasoning/thinking 原文）；null = 不需要
    val onThinkingDelta: ((String) -> Unit)? = null,
    // 协议 extraBody（助手思考配置渲染产物）；null = 不注入
    val extraBody: JsonObject? = null,
    // 统计收集器：非 null 时 runner 在轮始/首字/轮末/工具/usage 五点打点
    val stats: GenerationStatsCollector? = null,
    // 工具调用身份：派发归属随数据进工具体（#71 M1 身份即数据）；null = 无会话直调（空串哨兵）
    val toolIdentity: TurnIdentity? = null,
    val sampling: com.mine.minechat.core.domain.prompt.pipeline.SamplingParams? = null,
    val inputModalities: Set<com.mine.minechat.core.model.Modality>? = null,
    val onToolResult: ((com.mine.minechat.core.model.ToolResultContent) -> Unit)? = null,
)

// 过程可见态事件：步始（双 null）/ 工具起跑（名非空结果 null）/ 工具结果（双非空）
data class TaskAgentProgress(
    // 当前步（1 起）
    val step: Int,
    // 正在/刚完成的工具名；步始事件 = null
    val toolName: String?,
    // 工具结果原文；步始与工具起跑事件 = null
    val resultText: String?,
)