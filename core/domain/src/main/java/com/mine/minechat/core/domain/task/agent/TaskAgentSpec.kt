package com.mine.minechat.core.domain.task.agent

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.GenerationStatsCollector
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.CoroutineContext

/**
 * 一次任务代理的声明（任务代理底座方案 D2：「子代理」= Spec 的一次运行实例，不是类层级）。
 * 消费者拼好一切再进来——runner 对 Spec 零加工：
 *  - 种子消息零宏零管线（红线 1：永不进 PromptBuilder / ST 四件套）；
 *  - 模型已解析成 wire 名 + 服务商（D6：解析策略归消费者——压缩走 TaskModelResolver、
 *    沉淀走会话模型校验链，各自现持各自的解析与可读失败）；
 *  - 工具集空 = 单发退化形态（合法：压缩块 / 未来融合即此形态；ToolCalls 事件被忽略）。
 */
data class TaskAgentSpec(
    /** 种子消息（system + user，消费者拼好；回环中由 runner 追加 assistant / tool 消息）。 */
    val seed: List<PromptMessage>,
    /** 请求用模型名（wire id，非库主键——消费者已解析）。 */
    val wireModelId: String,
    /** 已解析的服务商（查表与校验归消费者，失败文本各自出）。 */
    val provider: Provider,
    /** 本任务可用工具集；空 = 单发（模型幻觉的 ToolCalls 当没看见，现状口径）。 */
    val tools: List<Tool> = emptyList(),
    /** 步数闸：1 = 单发；回环型由消费者给（沉淀 = [com.mine.minechat.core.memory.consolidate.MemoryConsolidator.MAX_STEPS]）。 */
    val maxSteps: Int = 1,
    /**
     * D13 过程可见态：步始 + 每次工具结果各发一枚（纯内存回调，零落盘；回环型才值得挂，单发秒级不挂）。
     * 热路径纪律：事件只有三字段，**不含文本增量**。
     */
    val onProgress: ((TaskAgentProgress) -> Unit)? = null,
    /**
     * 每次请求前回调**完整历史快照**（suspend：消费方可增量持久化子会话 transcript，T4；
     * 顺序 = 实际发送顺序；只在回环型/持久化场景挂）。
     */
    val onHistory: (suspend (List<PromptMessage>) -> Unit)? = null,
    /** 正文增量（T4 子会话页面：边跑边看；null = 不需要）。 */
    val onTextDelta: ((String) -> Unit)? = null,
    /** 思考增量（T4 子会话页面：模型 reasoning/thinking 原文；null = 不需要）。 */
    val onThinkingDelta: ((String) -> Unit)? = null,
    /** 协议 extraBody（与主聊天同源：助手思考配置渲染产物；null = 不注入）——思考档位继承。 */
    val extraBody: JsonObject? = null,
    /** 统计收集器（统计栏对齐 2026-10-22）：非 null 时 runner 在轮始/首字/轮末/工具/usage 五点打点。 */
    val stats: GenerationStatsCollector? = null,
    /**
     * 工具执行协程上下文（通用名，不破 D1 薄约束——runner 只透传不解读）：
     * 消费者把「本回环的派发身份」（如 [com.mine.minechat.core.domain.tool.AgentSessionContext]）
     * 经此注入，工具在回环内 invoke 时即读到正确归属——子代理回环带 (childId, 终稿消息 id)，
     * 孙代自然挂子代理名下（归属修正 2026-10-22）；null = 不包裹（单发/压缩等无工具回环照旧零开销）。
     */
    val toolContext: CoroutineContext? = null,
)

/**
 * D13 过程可见态：**三种事件**——步始（双 null）/ 工具起跑（名非空、结果 null：执行中即显行，
 * 子代理页 running 工具行 2026-10-22 补）/ 工具结果（双非空）。纯内存回调，零落盘；回环型才值得挂，单发秒级不挂。
 * 热路径纪律：事件只有三字段，**不含文本增量**。
 */
data class TaskAgentProgress(
    /** 当前步（1 起）。 */
    val step: Int,
    /** 正在/刚完成的工具名；步始事件 = null。 */
    val toolName: String?,
    /** 工具结果原文（含错误结果）；步始与**工具起跑**事件 = null（起跑与结果的区分 = 结果字段是否落地）。 */
    val resultText: String?,
)
