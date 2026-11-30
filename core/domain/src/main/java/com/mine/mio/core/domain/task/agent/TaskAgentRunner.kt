package com.mine.mio.core.domain.task.agent

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.tool.RequestErrorContext
import com.mine.mio.core.domain.tool.RequestErrorDecision
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.TurnStoppingContext
import com.mine.mio.core.domain.tool.TurnStoppingDecision
import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.chatRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.buildJsonObject

// 任务代理唯一运行时：把一个 LLM 任务跑完（单发与带工具回环共用），与 AgentLoop 对齐
// pre-step / request / request-error / post-step / turn-stopping 钩子与连续只读工具并行语义。
class TaskAgentRunner(private val streams: ChatStreamRepository) {

    // 跑一次任务代理；单发形态（tools 空）忽略一切 ToolCalls 事件。
    suspend fun run(spec: TaskAgentSpec): TaskAgentOutcome {
        val history = spec.seed.toMutableList()
        var usageTotal: TokenUsage? = null
        var step = 0
        var totalToolCalls = 0
        var stopContinuations = 0
        while (step < spec.maxSteps) {
            step++
            val tools = spec.toolsForStep?.invoke(step) ?: spec.tools
            val definitions = tools.map { it.definition }
            val prepared = spec.prepareMessages?.invoke(history, definitions.mapTo(hashSetOf()) { it.name }) ?: history
            val identity = spec.toolIdentity
            val sid = identity?.sessionId
            val aid = identity?.assistantId
            val rid = identity?.runId
            val preStep = spec.hooks.evaluatePreStep(step, prepared, sid, aid, rid)
            preStep.rejectedReason?.let { return TaskAgentOutcome.Failed("pre-step 被拒绝：$it") }
            var activeMessages = preStep.messages
            val stepResult = executeModelStep(spec, step, activeMessages, definitions, history)
            if (stepResult is StepAttemptOutcome.FailedOutcome) return TaskAgentOutcome.Failed(stepResult.message)
            val ok = stepResult as StepAttemptOutcome.Success
            ok.usage?.let { usageTotal = accumulate(usageTotal, it) }
            if (ok.rewrittenMessages != null) {
                history.clear()
                history.addAll(ok.rewrittenMessages)
            }
            val assistantMsg = PromptMessage(
                role = "assistant",
                texts = listOf(ok.text),
                toolCalls = ok.calls,
                nativeBlocks = ok.blocks,
                blockOrder = ok.order,
                reasoning = ok.reasoning.takeIf { it.isNotEmpty() && spec.provider.thinkingPassback } ?: "",
            )
            if (ok.calls.isEmpty()) {
                if (stopContinuations < spec.maxStopContinuations && step < spec.maxSteps && sid != null) {
                    val stopDecision = spec.hooks.turnStopping(
                        TurnStoppingContext(
                            sessionId = sid,
                            step = step,
                            continuationCount = stopContinuations,
                            lastAssistantText = ok.text,
                            toolCallCount = totalToolCalls,
                            assistantId = aid,
                            runId = rid,
                        ),
                    )
                    if (stopDecision is TurnStoppingDecision.Continue) {
                        stopContinuations++
                        history += assistantMsg
                        history += stopDecision.injectedMessage
                        continue
                    }
                }
                return TaskAgentOutcome.Success(
                    TaskAgentResult(text = ok.text, usage = usageTotal, steps = step),
                )
            }
            totalToolCalls += ok.calls.size
            history += assistantMsg
            val outcomes = executeToolBatch(spec, tools, ok.calls, step)
            // 视觉通道延迟追尾：同一轮并发多工具时，必须把全部 role="tool" 回执连续排完后再追加 user 图片消息，防 OpenAI/Claude/Gemini 400。
            val pendingImageMessages = mutableListOf<PromptMessage>()
            for ((call, result, elapsedMs) in outcomes) {
                spec.onToolResult?.invoke(result)
                spec.stats?.onToolRun(elapsedMs)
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
                    pendingImageMessages += PromptMessage(
                        role = "user",
                        texts = listOf("（${call.name} 返回的图片）"),
                        images = result.modelImages.map { PromptImage(it) },
                    )
                }
            }
            history += pendingImageMessages
            val postStep = spec.hooks.evaluatePostStep(step, history.toList(), sid, aid, rid)
            if (postStep.rewritten) {
                history.clear()
                history.addAll(postStep.messages)
            }
        }
        return TaskAgentOutcome.StepsExhausted(
            TaskAgentResult(text = "", usage = usageTotal, steps = step),
        )
    }

    private sealed interface StepAttemptOutcome {
        data class FailedOutcome(val message: String) : StepAttemptOutcome
        data class Success(
            val text: String,
            val reasoning: String,
            val blocks: List<NativeBlock>,
            val order: List<BlockKind>,
            val calls: List<ToolCall>,
            val usage: TokenUsage?,
            val rewrittenMessages: List<PromptMessage>?,
        ) : StepAttemptOutcome
    }

    private suspend fun executeModelStep(
        spec: TaskAgentSpec,
        step: Int,
        initialMessages: List<PromptMessage>,
        definitions: List<com.mine.mio.core.model.ToolDefinition>,
        history: List<PromptMessage>,
    ): StepAttemptOutcome {
        val identity = spec.toolIdentity
        val sid = identity?.sessionId
        val aid = identity?.assistantId
        val rid = identity?.runId
        var activeMessages = initialMessages
        var rewrittenMessages: List<PromptMessage>? = null
        var retries = 0
        while (true) {
            val gate = spec.hooks.evaluateRequest(
                step = step,
                model = spec.model.wireId,
                sessionId = sid,
                assistantId = aid,
                runId = rid,
            )
            gate.blockedReason?.let { return StepAttemptOutcome.FailedOutcome("request 被阻断：$it") }
            spec.stats?.onRoundStart(System.currentTimeMillis())
            spec.onProgress?.invoke(TaskAgentProgress(step = step, toolName = null, resultText = null))
            // 每请求前的完整历史快照，供消费方增量持久化 transcript
            spec.onHistory?.invoke(history.toList())
            val text = StringBuilder()
            val reasoning = StringBuilder()
            val blocks = mutableListOf<NativeBlock>()
            var order = emptyList<BlockKind>()
            var calls: List<ToolCall> = emptyList()
            var failure: String? = null
            var usage: TokenUsage? = null
            var roundHasDelta = false
            val baseRequest = spec.model.chatRequest(spec.provider, activeMessages, definitions)
            val request = baseRequest.copy(
                temperature = gate.temperatureOverride ?: baseRequest.temperature,
                maxTokens = gate.maxTokensOverride ?: baseRequest.maxTokens,
                extraBody = mergeExtraBody(baseRequest.extraBody, gate.extraBodyPatch),
                extraHeaders = if (gate.extraHeaders.isEmpty()) baseRequest.extraHeaders else baseRequest.extraHeaders + gate.extraHeaders,
            )
            val thrown: Throwable? = try {
                streams.stream(request).collect { event ->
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
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                e
            }
            if (thrown == null && failure == null) {
                spec.stats?.onRoundEnd(System.currentTimeMillis())
                return StepAttemptOutcome.Success(
                    text = text.toString(),
                    reasoning = reasoning.toString(),
                    blocks = blocks,
                    order = order,
                    calls = calls,
                    usage = usage,
                    rewrittenMessages = rewrittenMessages,
                )
            }
            val err = thrown ?: RuntimeException(failure ?: "请求失败")
            val retryDecision = spec.hooks.requestError(
                RequestErrorContext(
                    step = step,
                    modelId = spec.model.id,
                    error = err,
                    attempt = retries + 1,
                    sawContent = roundHasDelta,
                    messages = activeMessages,
                    sessionId = sid,
                    assistantId = aid,
                    runId = rid,
                ),
            )
            if (retryDecision is RequestErrorDecision.Retry) {
                if (retryDecision.consumeTransientAttempt) retries++
                retryDecision.rewrittenMessages?.let {
                    activeMessages = it
                    rewrittenMessages = it
                }
                if (retryDecision.delayMs > 0L) delay(retryDecision.delayMs)
                continue
            }
            if (thrown != null) throw thrown
            return StepAttemptOutcome.FailedOutcome(failure ?: "请求失败")
        }
    }

    private data class ToolExecOutcome(
        val call: ToolCall,
        val result: ToolResultContent,
        val elapsedMs: Long,
    )

    private suspend fun executeToolBatch(
        spec: TaskAgentSpec,
        tools: List<Tool>,
        calls: List<ToolCall>,
        step: Int,
    ): List<ToolExecOutcome> = coroutineScope {
        val toolByName = tools.associateBy { it.definition.name }
        val semaphore = Semaphore(spec.toolConcurrency.coerceAtLeast(1))
        val out = ArrayList<ToolExecOutcome>(calls.size)

        suspend fun runOne(call: ToolCall): ToolExecOutcome {
            spec.onProgress?.invoke(TaskAgentProgress(step = step, toolName = call.name, resultText = null))
            val toolStart = System.currentTimeMillis()
            val identity = spec.toolIdentity
            val tool = toolByName[call.name]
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
                    toolRound = step,
                    toolScopeId = identity?.toolScopeId,
                    workspace = identity?.workspace,
                    workspaceConfig = identity?.workspaceConfig,
                    context = identity?.context ?: RunContext(),
                    assistantId = identity?.assistantId,
                    runId = identity?.runId,
                )
                try {
                    t.invoke(call.arguments, callCtx)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ToolResultContent("工具执行失败：${e.message ?: e::class.simpleName}", isError = true)
                }
            } ?: ToolResultContent("❌ 未知工具 ${call.name}。", isError = true)
            return ToolExecOutcome(call, result, System.currentTimeMillis() - toolStart)
        }

        val segments = com.mine.mio.core.domain.tool.partitionToolBatches(calls) { name ->
            toolByName[name]?.definition?.effectiveExecutionMode() == ToolExecutionMode.PARALLEL
        }
        for (segment in segments) {
            when (segment) {
                is com.mine.mio.core.domain.tool.ToolExecutionSegment.Exclusive -> out += runOne(segment.call)
                is com.mine.mio.core.domain.tool.ToolExecutionSegment.Parallel -> {
                    if (segment.calls.size == 1) {
                        out += runOne(segment.calls[0])
                    } else {
                        out += segment.calls.map { call -> async { semaphore.withPermit { runOne(call) } } }.awaitAll()
                    }
                }
            }
        }
        out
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

    private fun mergeExtraBody(
        base: kotlinx.serialization.json.JsonObject?,
        patch: kotlinx.serialization.json.JsonObject?,
    ): kotlinx.serialization.json.JsonObject? {
        if (patch == null || patch.isEmpty()) return base
        if (base == null || base.isEmpty()) return patch
        return buildJsonObject {
            base.forEach { (k, v) -> put(k, v) }
            patch.forEach { (k, v) -> put(k, v) }
        }
    }
}