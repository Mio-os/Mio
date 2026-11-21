package com.mine.minechat.core.domain.task.agent

import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.chatRequest
import com.mine.minechat.core.model.Modality
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.TokenUsage

// 任务代理唯一运行时：把一个 LLM 任务跑完（单发与带工具回环共用），只管「怎么跑」，
// 「跑什么」全在消费者的 Spec；异常不吞，原样上抛由消费者壳裁定。
class TaskAgentRunner(private val streams: ChatStreamRepository) {

    // 跑一次任务代理；单发形态（tools 空）忽略一切 ToolCalls 事件。
    suspend fun run(spec: TaskAgentSpec): TaskAgentOutcome {
        val history = spec.seed.toMutableList()
        var usageTotal: TokenUsage? = null
        var step = 0
        while (step < spec.maxSteps) {
            step++
            val tools = spec.toolsForStep?.invoke(step) ?: spec.tools
            val definitions = tools.map { it.definition }
            val messages = spec.prepareMessages?.invoke(history, definitions.mapTo(hashSetOf()) { it.name }) ?: history
            spec.stats?.onRoundStart(System.currentTimeMillis())
            spec.onProgress?.invoke(TaskAgentProgress(step = step, toolName = null, resultText = null))
            // 每请求前的完整历史快照，供消费方增量持久化 transcript
            spec.onHistory?.invoke(history.toList())
            val text = StringBuilder()
            // 本轮思考原文：思考回传开时随 in-loop assistant 消息发回（DeepSeek 系工具序列要求 reasoning_content）
            val reasoning = StringBuilder()
            val blocks = mutableListOf<com.mine.minechat.core.model.NativeBlock>()
            var order = emptyList<com.mine.minechat.core.model.BlockKind>()
            var calls: List<ToolCall> = emptyList()
            var failure: String? = null
            var usage: TokenUsage? = null
            var roundHasDelta = false
            streams.stream(
                spec.model.chatRequest(spec.provider, messages, definitions),
            ).collect { event ->
                when (event) {
                    is ChatStreamEvent.TextDelta -> {
                        if (!roundHasDelta) { roundHasDelta = true; spec.stats?.onFirstToken(System.currentTimeMillis()) }
                        text.append(event.text)
                        spec.onTextDelta?.invoke(event.text)
                    }
                    is ChatStreamEvent.ThinkingDelta -> {
                        if (!roundHasDelta) { roundHasDelta = true; spec.stats?.onFirstToken(System.currentTimeMillis()) }
                        reasoning.append(event.text)
                        spec.onThinkingDelta?.invoke(event.text)
                    }
                    is ChatStreamEvent.NativeBlockReceived -> blocks += event.block
                    is ChatStreamEvent.ContentOrder -> order = event.kinds
                    is ChatStreamEvent.ToolCalls -> if (definitions.isNotEmpty()) calls = event.calls
                    is ChatStreamEvent.Failed -> failure = event.message
                    is ChatStreamEvent.Done -> {
                        usage = event.usage
                        event.usage?.let { spec.stats?.onUsage(it) }
                    }
                    else -> Unit
                }
            }
            if (failure == null) spec.stats?.onRoundEnd(System.currentTimeMillis())
            usage?.let { usageTotal = accumulate(usageTotal, it) }
            failure?.let { return TaskAgentOutcome.Failed(it) }
            if (calls.isEmpty()) {
                return TaskAgentOutcome.Success(
                    TaskAgentResult(text = text.toString(), usage = usageTotal, steps = step),
                )
            }
            // assistant 回合 + 各工具结果 role=tool 回填；reasoning = 思考回传（提供商开关，OpenAI 消费）
            history += PromptMessage(
                role = "assistant",
                texts = listOf(text.toString()),
                toolCalls = calls,
                nativeBlocks = blocks,
                blockOrder = order,
                reasoning = reasoning.toString().takeIf { it.isNotEmpty() && spec.provider.thinkingPassback } ?: "",
            )
            val identity = spec.toolIdentity
            for (call in calls) {
                val tool = tools.find { it.definition.name == call.name }
                // 工具起跑事件：名到、结果未回，供消费方即显「执行中」行
                spec.onProgress?.invoke(TaskAgentProgress(step = step, toolName = call.name, resultText = null))
                val toolStart = System.currentTimeMillis()
                // 身份即数据：调用身份从 spec 快照构造，随实参进工具体
                val result = tool?.let { t ->
                    val callCtx = ToolCallContext(
                        tool = t,
                        name = call.name,
                        arguments = call.arguments,
                        sessionId = identity?.sessionId.orEmpty(),
                        replyId = identity?.replyId,
                        runSource = identity?.runSource,
                        rootSessionId = identity?.rootSessionId,
                        goalRound = identity?.goalRound,
                        callId = call.id,
                        toolScopeId = identity?.toolScopeId,
                        workspace = identity?.workspace,
                        workspaceConfig = identity?.workspaceConfig,
                        context = identity?.context ?: com.mine.minechat.core.model.RunContext(),
                    )
                    t.invoke(call.arguments, callCtx)
                } ?: ToolResultContent("❌ 未知工具 ${call.name}。", isError = true)
                spec.onToolResult?.invoke(result)
                spec.stats?.onToolRun(System.currentTimeMillis() - toolStart)
                spec.onProgress?.invoke(
                    TaskAgentProgress(step = step, toolName = call.name, resultText = result.text),
                )
                history += PromptMessage(
                    role = "tool",
                    texts = listOf(result.text),
                    toolCallId = call.id,
                    toolName = call.name,
                )
                if (Modality.IMAGE in spec.model.inputModalities && result.modelImages.isNotEmpty()) {
                    history += PromptMessage("user", emptyList(), result.modelImages.map { com.mine.minechat.core.model.PromptImage(it) })
                }
            }
        }
        return TaskAgentOutcome.StepsExhausted(
            TaskAgentResult(text = "", usage = usageTotal, steps = step),
        )
    }

    // 多步 usage 求和；全 null 保持 null（服务端不回就不硬造账）。
    private fun accumulate(total: TokenUsage?, add: TokenUsage): TokenUsage {
        if (total == null) return add
        return TokenUsage(
            promptTokens = total.promptTokens + add.promptTokens,
            cachedTokens = total.cachedTokens + add.cachedTokens,
            completionTokens = total.completionTokens + add.completionTokens,
        )
    }
}