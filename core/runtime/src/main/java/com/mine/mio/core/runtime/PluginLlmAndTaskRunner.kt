package com.mine.mio.core.runtime

import com.mine.mio.core.agent.AgentInbox
import com.mine.mio.core.agent.AgentLoop
import com.mine.mio.core.agent.AgentPorts
import com.mine.mio.core.agent.AgentRunResult
import com.mine.mio.core.agent.AgentSessionInfo
import com.mine.mio.core.agent.AgentStepResult
import com.mine.mio.core.agent.AgentToolOutcome
import com.mine.mio.core.agent.AgentToolsResult
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.PluginAgentTaskInput
import com.mine.mio.core.domain.tool.PluginAgentTaskResult
import com.mine.mio.core.domain.tool.PluginLlmCompleteInput
import com.mine.mio.core.domain.tool.PluginLlmCompleteResult
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.chatRequest
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

// 钩子/插件子任务递归深度标记（P0-1 护栏 1）：防止 turn.before -> runTask -> turn.before 无限递归。
class HookTaskDepth(
    val depth: Int,
    val originPluginId: String,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<HookTaskDepth>
}

// 插件与钩子内「无会话模型补全 (mio.llm.complete)」与「隔离 Agent 子任务 (mio.agent.runTask)」统一执行器（100% 纯 JVM，全平台共用）。
// 四道生产护栏：
// 1. 递归深度封顶 MAX_HOOK_TASK_DEPTH = 1 + 隔离循环强制 AgentHookBus.EMPTY 与零 TurnLifecyclePipeline；
// 2. 强制超时护栏（1s..120s）且完整继承父协程取消链；
// 3. 最小工具权限：默认零工具，仅在显式请求 allowedTools 且持有 tools.invoke 时按白名单放行（永不放行 agent 嵌套派发）；
// 4. 全脱敏结果：走标准 ModelRepository + ProviderRepository + ChatStreamRepository，永不向沙箱暴露 API Key。
class PluginLlmAndTaskRunner(
    private val models: ModelRepository,
    private val providers: ProviderRepository,
    private val chatStream: ChatStreamRepository,
    private val fallbackModelId: () -> String? = { null },
    private val toolCatalog: (() -> ToolCatalog?)? = null,
    private val toolDispatcher: (() -> ToolDispatcher?)? = null,
) {
    suspend fun llmComplete(
        pluginId: String,
        input: PluginLlmCompleteInput,
    ): PluginLlmCompleteResult {
        val promptMessages = buildPromptMessages(input)
        require(promptMessages.isNotEmpty()) { "mio.llm.complete 必须提供非空 prompt 或 messages" }
        val (model, provider) = resolveModelAndProvider(input.modelId)
        val timeoutMs = input.timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        val started = System.nanoTime()
        val collected = withTimeout(timeoutMs) {
            val baseReq = model.chatRequest(provider = provider, messages = promptMessages)
            val req = baseReq.copy(
                temperature = input.temperature ?: baseReq.temperature,
                maxTokens = input.maxTokens ?: baseReq.maxTokens,
            )
            collectStream(req)
        }
        val durationMs = (System.nanoTime() - started) / 1_000_000L
        return PluginLlmCompleteResult(
            text = collected.text,
            reasoning = collected.reasoning,
            modelId = model.id,
            promptTokens = collected.usage?.promptTokens ?: 0,
            completionTokens = collected.usage?.completionTokens ?: 0,
            totalTokens = collected.usage?.let { it.promptTokens + it.completionTokens } ?: 0,
            durationMs = durationMs,
        )
    }

    suspend fun runAgentTask(
        pluginId: String,
        input: PluginAgentTaskInput,
        allowToolInvoke: Boolean = false,
    ): PluginAgentTaskResult {
        val prompt = input.prompt.trim()
        require(prompt.isNotEmpty()) { "mio.agent.runTask 必须提供非空 prompt" }
        val currentDepth = coroutineContext[HookTaskDepth]?.depth ?: 0
        check(currentDepth < MAX_HOOK_TASK_DEPTH) {
            "mio.agent.runTask 递归深度超限（当前=$currentDepth，上限=$MAX_HOOK_TASK_DEPTH）"
        }
        val requestedTools = input.allowedTools.map(String::trim).filter(String::isNotEmpty).distinct()
        if (requestedTools.isNotEmpty() && !allowToolInvoke) {
            throw IllegalStateException("mio.agent.runTask 请求工具白名单需要插件同时声明 \"tools.invoke\" 权限")
        }
        val (model, provider) = resolveModelAndProvider(input.modelId)
        val maxSteps = input.maxSteps.coerceIn(1, MAX_TASK_STEPS)
        val timeoutMs = input.timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        val allowedSet = requestedTools.filterNot { it == AGENT_TOOL_ID }.toSet()
        val definitions: List<ToolDefinition> = if (allowedSet.isEmpty()) {
            emptyList()
        } else {
            toolCatalog?.invoke()?.all()?.map { it.definition }?.filter { it.name in allowedSet }.orEmpty()
        }
        val dispatcher = if (definitions.isEmpty()) null else toolDispatcher?.invoke()
        val taskSessionId = "plugin-task:$pluginId:${UUID.randomUUID()}"
        val identity = TurnIdentity(
            sessionId = taskSessionId,
            runSource = RunSource.SUBAGENT,
            allowedToolNames = allowedSet,
            offeredToolNames = definitions.mapTo(hashSetOf()) { it.name },
        )

        var lastText = ""
        var totalPrompt = 0
        var totalCompletion = 0
        var totalTokens = 0
        var totalToolCalls = 0
        val started = System.nanoTime()

        val runResult: AgentRunResult = withTimeout(timeoutMs) {
            withContext(HookTaskDepth(depth = currentDepth + 1, originPluginId = pluginId)) {
                val ports = object : AgentPorts<String> {
                    override suspend fun assemble(step: Int, input: String): List<PromptMessage> = buildList {
                        inputSystemMessage(input)
                    }
                    override suspend fun request(
                        step: Int,
                        messages: List<PromptMessage>,
                        keepTailMessages: Int,
                    ): AgentStepResult {
                        val baseReq = model.chatRequest(provider = provider, messages = messages, tools = definitions)
                        val req = baseReq.copy(
                            temperature = input.temperature ?: baseReq.temperature,
                            maxTokens = input.maxTokens ?: baseReq.maxTokens,
                        )
                        val collected = collectStream(req)
                        if (collected.text.isNotBlank()) lastText = collected.text
                        collected.usage?.let { u ->
                            totalPrompt += u.promptTokens
                            totalCompletion += u.completionTokens
                            totalTokens += (u.promptTokens + u.completionTokens)
                        }
                        return AgentStepResult(
                            text = collected.text,
                            toolCalls = collected.toolCalls,
                            usage = collected.usage,
                            assistant = PromptMessage(
                                role = "assistant",
                                texts = collected.text.takeIf { it.isNotBlank() }?.let(::listOf).orEmpty(),
                                toolCalls = collected.toolCalls,
                                nativeBlocks = collected.nativeBlocks,
                                blockOrder = collected.blockOrder,
                                reasoning = collected.reasoning.takeIf { it.isNotEmpty() && provider.thinkingPassback }.orEmpty(),
                            ),
                        )
                    }

                    override suspend fun executeTools(step: Int, calls: List<ToolCall>): AgentToolsResult {
                        val activeDispatcher = dispatcher
                            ?: error("mio.agent.runTask 未提供可用工具分发器")
                        val toolMessages = mutableListOf<PromptMessage>()
                        val outcomes = mutableListOf<AgentToolOutcome>()
                        var chars = 0
                        for (call in calls) {
                            totalToolCalls++
                            val res = if (call.name !in allowedSet) {
                                com.mine.mio.core.model.ToolResultContent("工具「${call.name}」不在 allowedTools 白名单内", isError = true)
                            } else {
                                activeDispatcher.dispatch(call.name, call.arguments, identity, call.id)
                            }
                            chars += res.text.length
                            outcomes += AgentToolOutcome(callId = call.id, isError = res.isError, text = res.text)
                            toolMessages += PromptMessage(
                                role = "tool",
                                texts = listOf(res.text),
                                toolCallId = call.id,
                                toolName = call.name,
                            )
                        }
                        return AgentToolsResult(messages = toolMessages, resultChars = chars, outcomes = outcomes)
                    }

                    override suspend fun finish(result: AgentRunResult) = Unit

                    private fun MutableList<PromptMessage>.inputSystemMessage(userPrompt: String) {
                        input.systemPrompt?.trim()?.takeIf { it.isNotEmpty() }?.let { sys ->
                            add(PromptMessage(role = "system", texts = listOf(sys)))
                        }
                        add(PromptMessage(role = "user", texts = listOf(userPrompt)))
                    }
                }
                val loop = AgentLoop(
                    ports = ports,
                    info = AgentSessionInfo(
                        sessionId = taskSessionId,
                        assistantId = "",
                        modelWireId = model.wireId,
                    ),
                    inbox = AgentInbox(),
                    maxSteps = maxSteps,
                    hooks = AgentHookBus.EMPTY,
                )
                loop.run(prompt)
            }
        }
        val durationMs = (System.nanoTime() - started) / 1_000_000L
        return PluginAgentTaskResult(
            text = lastText,
            steps = runResult.steps,
            modelId = model.id,
            toolCallsUsed = totalToolCalls,
            promptTokens = totalPrompt,
            completionTokens = totalCompletion,
            totalTokens = totalTokens,
            durationMs = durationMs,
        )
    }

    private fun buildPromptMessages(input: PluginLlmCompleteInput): List<PromptMessage> = buildList {
        input.systemPrompt?.trim()?.takeIf { it.isNotEmpty() }?.let { sys ->
            add(PromptMessage(role = "system", texts = listOf(sys)))
        }
        if (input.messages.isNotEmpty()) {
            input.messages.forEach { msg ->
                val role = msg.role.trim().lowercase().ifBlank { "user" }
                if (msg.content.isNotEmpty()) {
                    add(PromptMessage(role = role, texts = listOf(msg.content)))
                }
            }
        }
        input.prompt.trim().takeIf { it.isNotEmpty() }?.let { p ->
            add(PromptMessage(role = "user", texts = listOf(p)))
        }
    }

    private suspend fun resolveModelAndProvider(requestedModelId: String?): Pair<ModelInfo, Provider> {
        val targetId = requestedModelId?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackModelId()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("未指定 modelId 且当前无默认聊天模型")
        val model = models.getById(targetId)
            ?: throw IllegalArgumentException("指定的模型不存在：$targetId")
        val provider = providers.getById(model.providerId)
            ?: throw IllegalStateException("模型所属服务商不存在：${model.providerId}")
        return model to provider
    }

    private data class CollectedStream(
        val text: String,
        val reasoning: String,
        val toolCalls: List<ToolCall>,
        val nativeBlocks: List<NativeBlock>,
        val blockOrder: List<BlockKind>,
        val usage: TokenUsage?,
    )

    private suspend fun collectStream(req: com.mine.mio.core.model.ChatStreamRequest): CollectedStream {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val toolCalls = mutableListOf<ToolCall>()
        val nativeBlocks = mutableListOf<NativeBlock>()
        var blockOrder = emptyList<BlockKind>()
        var usage: TokenUsage? = null
        chatStream.stream(req).collect { ev ->
            when (ev) {
                is ChatStreamEvent.TextDelta -> text.append(ev.text)
                is ChatStreamEvent.ThinkingDelta -> reasoning.append(ev.text)
                is ChatStreamEvent.ToolCalls -> toolCalls += ev.calls
                is ChatStreamEvent.NativeBlockReceived -> nativeBlocks += ev.block
                is ChatStreamEvent.ContentOrder -> blockOrder = ev.kinds
                is ChatStreamEvent.Done -> if (ev.usage != null) usage = ev.usage
                is ChatStreamEvent.Failed -> throw IllegalStateException("模型调用失败：${ev.message}")
                is ChatStreamEvent.ToolCallStart, is ChatStreamEvent.SearchReport -> Unit
            }
        }
        return CollectedStream(
            text = text.toString(),
            reasoning = reasoning.toString(),
            toolCalls = toolCalls,
            nativeBlocks = nativeBlocks,
            blockOrder = blockOrder,
            usage = usage,
        )
    }

    companion object {
        const val MAX_HOOK_TASK_DEPTH = 1
        const val MAX_TASK_STEPS = 12
        const val MIN_TIMEOUT_MS = 1_000L
        const val MAX_TIMEOUT_MS = 120_000L
    }
}
