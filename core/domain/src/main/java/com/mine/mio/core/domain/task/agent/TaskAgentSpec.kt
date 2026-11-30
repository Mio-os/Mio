package com.mine.mio.core.domain.task.agent

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.ModelInfo

// 一次任务代理的声明：消费者拼好一切再进来，runner 对 Spec 零加工
data class TaskAgentSpec(
    // 种子消息（system + user，消费者拼好）
    val seed: List<PromptMessage>,
    val model: ModelInfo,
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
    // 统计收集器：非 null 时 runner 在轮始/首字/轮末/工具/usage 五点打点
    val stats: GenerationStatsCollector? = null,
    // 工具调用身份：派发归属随数据进工具体（#71 M1 身份即数据）；null = 无会话直调（空串哨兵）
    val toolIdentity: TurnIdentity? = null,
    val onToolResult: ((com.mine.mio.core.model.ToolResultContent) -> Unit)? = null,
    val toolsForStep: (suspend (Int) -> List<Tool>)? = null,
    val prepareMessages: (suspend (List<PromptMessage>, Set<String>) -> List<PromptMessage>)? = null,
    // 步级/请求级统一钩子总线：默认空放行；传入时与主循环共用 pre-step / request / request-error / post-step / turn-stopping 语义。
    val hooks: com.mine.mio.core.domain.tool.AgentHookBus = com.mine.mio.core.domain.tool.AgentHookBus.EMPTY,
    // Stop 钩子同轮续跑上限（对齐 AgentLoop.DEFAULT_MAX_STOP_CONTINUATIONS = 3）。
    val maxStopContinuations: Int = 3,
    // 连续只读/并行工具段并发度上限（对齐 ToolBatch.DEFAULT_TOOL_CONCURRENCY = 6）。
    val toolConcurrency: Int = 6,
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