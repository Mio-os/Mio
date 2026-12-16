package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentPorts
import com.mine.mio.core.agent.AgentRunResult
import com.mine.mio.core.agent.AgentStepResult
import com.mine.mio.core.agent.AgentToolsResult
import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.PendingKind
import com.mine.mio.core.agent.steerContext
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.toolloop.ToolLoopBudget
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.chatRequest
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.resolveVideoInput
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowPorts
import kotlinx.coroutines.CancellationException
import com.mine.mio.core.domain.session.withTraceFields
import com.mine.mio.core.domain.session.traceInterval
import kotlinx.serialization.json.put

// AgentPorts 的聊天实现：把一次模型请求 / 一轮工具 / 轮间压缩 / 收尾落库接进 core:agent 的循环。
// 保存一次生成的上下文，是 per-generate 的临时对象而非单例；事件由循环发，这里不落事件。
class ChatAgentPorts(
    private val assistant: Assistant,
    // 本轮生成身份（会话/锚/唤醒源/根会话）：快照进 ports，随每次工具派发下传——身份即数据。
    private val identity: com.mine.mio.core.domain.tool.TurnIdentity,
    // 逐请求解析：每步现取（模型+服务商+会话配置+工具表），中途改 session 行下一步立刻生效。
    private val resolveTurn: suspend () -> ResolvedTurn,
    // 组装一步的请求（ST 管线在消费者侧；这里只收结果）。
    private val assembler: suspend (List<ChatMessagePart>) -> AssembledPrompt,
    private val chatStreamRepo: ChatStreamRepository,
    private val toolDispatcher: ToolDispatcher,
    private val compactor: ToolLoopCompactor?,
    private val parts: MutableList<ChatMessagePart>,
    private val stats: GenerationStatsCollector,
    private val onDelta: (List<ChatMessagePart>) -> Unit,
    private val onFirstToken: () -> Unit,
    private val onRoundAwaiting: () -> Unit,
    private val persist: suspend (List<ChatMessagePart>, String?, TokenUsage?, TokenUsage?, GenerationStats?, Long, Long) -> Unit,
    private val startedAt: Long,
    // 工具闭合边界即时增量落库口（可选）：每轮工具执行完即增量落库，失败仅记日志不影响继续执行。
    private val onCheckpoint: (suspend (List<ChatMessagePart>, Int, String?, TokenUsage?, TokenUsage?, GenerationStats?, Long) -> Unit)? = null,
    // 流式事件上报口（内核转发到 Flow<KernelEvent>）；默认零成本。
    private val streamListener: AgentLoopListener = AgentLoopListener.None,
    private val landInputs: (suspend (List<PendingInput>) -> Boolean)? = null,
    private val currentIdentity: () -> com.mine.mio.core.domain.tool.TurnIdentity = { identity },
    private val allowSteer: Boolean = true,
    private val hooks: com.mine.mio.core.domain.tool.AgentHookBus = com.mine.mio.core.domain.tool.AgentHookBus.EMPTY,
    private val onCompacted: (suspend (Int) -> PromptMessage?)? = null,
    private val prefixRevisionProvider: (suspend () -> Any?)? = null,
    private val resolveModelById: (suspend (String) -> Pair<com.mine.mio.core.model.ModelInfo, Provider>?)? = null,
    private val includeDefaultRecoveryHooks: Boolean = true,
    private val includeOverflowRecoveryHook: Boolean = true,
    private val onSegmentReset: () -> Unit = {},
    private val preparePartsForPersistence: (List<ChatMessagePart>, Boolean) -> List<ChatMessagePart> = { parts, _ -> parts },
    private val compactionPolicy: StepCompactionPolicy = compactor?.let(::ToolLoopCompactionPolicy) ?: StepCompactionPolicy.Noop,
    private val flowHub: FlowTelemetryHub = FlowTelemetryHub.shared,
) : AgentPorts<List<ChatMessagePart>> {

    // 组装产物：扁平消息与工作区注入。
    data class AssembledPrompt(
        val messages: List<PromptMessage>,
        val workspace: com.mine.mio.core.domain.workspace.WorkspacePrompt? = null,
        val resolved: ResolvedTurn? = null,
    )

    // ResolvedTurn 已拆至同包 ResolvedTurn.kt（守 300 硬门）。

    private var comfyOffers = emptyMap<String,com.mine.mio.core.comfy.ComfyOffer>()
    private var offeredConfig: SessionConfig? = null
    private var offeredTools: Set<String>? = null
    private var offeredParallelTools: Set<String> = emptySet()
    private var offeredMediaCapabilities: com.mine.mio.core.model.ModelMediaCapabilities? = null
    private val overflowHook = if (includeOverflowRecoveryHook) compactor?.let { OverflowRecoveryHook(it, assistant, resolveTurn) } else null
    private val localImageOffloadHook = if (includeDefaultRecoveryHooks) ImageOffloadRecoveryHook() else null
    private val localRetryHook = if (includeDefaultRecoveryHooks) DefaultLlmRetryHook() else null
    private val effectiveErrorHooks = com.mine.mio.core.domain.tool.AgentHookBus.composite(
        hooks,
        com.mine.mio.core.domain.tool.AgentHookBus(listOfNotNull(overflowHook, localImageOffloadHook, localRetryHook)),
    )
    // 末轮真实 usage（persist 的 lastUsage 列与轮间预算共用）；由中断收尾读取。
    var lastRoundUsage: TokenUsage? = null
        private set
    private val replyBudget = ReplyBudgetTracker()
    fun persistenceStats(): GenerationStats = replyBudget.snapshot(stats.stats())
    // 当前段起点（插话段复位时刷新；persist 计时用）
    var segmentStartedAt = startedAt; private set
    // 上次检查点已落库的只读分片快照，用于计算增量追加起始下标（appendFromIndex）
    private var lastCheckpointedParts: List<ChatMessagePart> = emptyList()
    private var workspacePrompt: com.mine.mio.core.domain.workspace.WorkspacePrompt? = null
    private var streamStarted = false
    private var sawRoundContent = false
    private var lastResultChars = 0
    // 上一步请求用的模型 id（步边界换模检测基线；null = 首步未定）
    private var lastModelId: String? = null
    private var assembledTurn: ResolvedTurn? = null

    override suspend fun assemble(step: Int, input: List<ChatMessagePart>): List<PromptMessage> {
        val curId = currentIdentity()
        return flowHub.withFlow(
            from = FlowModules.INBOX,
            to = FlowModules.PROMPT,
            label = if (step == 0) "组装提示词与上下文" else "刷新第 $step 步上下文",
            sessionId = curId.sessionId,
            parentSessionId = curId.rootSessionId,
            runId = curId.runId ?: curId.replyId,
            fromPort = FlowPorts.INBOX_TURN,
            toPort = FlowPorts.BUS_ASSEMBLE,
            subTarget = "assemble",
        ) { handle ->
            val assembled = assembler(input)
            workspacePrompt = assembled.workspace
            assembledTurn = assembled.resolved
            handle.finish(FlowPhase.OK, label = "上下文组装完成", count = assembled.messages.size.toLong())
            assembled.messages
        }
    }

    override suspend fun prefixRevision(): Any? = prefixRevisionProvider?.invoke()

    override suspend fun request(step: Int, messages: List<PromptMessage>, keepTailMessages: Int): AgentStepResult =
        runRequest(step, messages, keepTailMessages, null, allowTools = true)

    override suspend fun request(
        step: Int,
        messages: List<PromptMessage>,
        keepTailMessages: Int,
        requestGate: com.mine.mio.core.domain.tool.RequestGateOutcome?,
    ): AgentStepResult = runRequest(step, messages, keepTailMessages, requestGate, allowTools = true)

    override suspend fun requestFinalSummary(step: Int, messages: List<PromptMessage>): AgentStepResult =
        runRequest(step, messages, 0, null, allowTools = false)

    private suspend fun runRequest(
        step: Int, messages: List<PromptMessage>, keepTailMessages: Int,
        requestGate: com.mine.mio.core.domain.tool.RequestGateOutcome?, allowTools: Boolean,
    ): AgentStepResult {
        streamStarted = false
        sawRoundContent = false
        var prepared = assembledTurn
        assembledTurn = null
        var activeMessages = messages
        var activeRewritten: List<PromptMessage>? = null
        var fallbackModelId: String? = null
        var retries = 0
        var attempt = 0
        while (true) {
            try {
                val number = ++attempt
                val preEvaluatedGate = if (number == 1 && fallbackModelId == null) requestGate else null
                return withTraceFields({ put("step", step); put("attempt", number) }) {
                    streamOnce(step, activeMessages, activeRewritten, prepared ?: resolveTurn(), fallbackModelId, preEvaluatedGate, allowTools)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 统一请求错误恢复链：先走外部插件（高优先级），再兜底内置溢出压缩 / 图片卸载 / 瞬态重试。
                val curId = currentIdentity()
                val hookRetry = effectiveErrorHooks.requestError(
                    com.mine.mio.core.domain.tool.RequestErrorContext(
                        step = step,
                        modelId = fallbackModelId ?: lastModelId,
                        error = e,
                        attempt = retries + 1,
                        sawContent = sawRoundContent,
                        messages = activeMessages,
                        keepTailMessages = keepTailMessages,
                        sessionId = curId.sessionId,
                        assistantId = curId.assistantId,
                        runId = curId.runId,
                    ),
                )
                if (hookRetry is com.mine.mio.core.domain.tool.RequestErrorDecision.Retry) {
                    if (hookRetry.consumeTransientAttempt) retries++
                    hookRetry.rewrittenMessages?.let {
                        activeMessages = it
                        activeRewritten = it
                        replyBudget.onHistoryRewritten()
                    }
                    hookRetry.fallbackModelId?.takeIf { it.isNotBlank() }?.let { fallbackModelId = it }
                    prepared = null
                    val reason = hookRetry.reason ?: LlmRetryPolicy.reasonOf(e)
                    if (hookRetry.consumeTransientAttempt || hookRetry.delayMs > 0L || hookRetry.fallbackModelId != null) {
                        if (ProbeGate.agentDebugOn) {
                            MineLog.w("Mio", "[重试] step=$step 第 ${retries.coerceAtLeast(1)}/${LlmRetryPolicy.MAX_RETRIES.coerceAtLeast(retries)} 次（$reason），${hookRetry.delayMs}ms 后重试")
                        }
                        streamListener.onRetry(retries.coerceAtLeast(1), LlmRetryPolicy.MAX_RETRIES.coerceAtLeast(retries), reason, hookRetry.delayMs)
                    }
                    if (hookRetry.delayMs > 0L) {
                        val retryFlow = flowHub.begin(
                            from = FlowModules.PROMPT,
                            to = FlowModules.LLM,
                            label = "等待重试 (${hookRetry.delayMs}ms)",
                            sessionId = curId.sessionId,
                            parentSessionId = curId.rootSessionId,
                            runId = curId.runId ?: curId.replyId,
                            fromPort = FlowPorts.BUS_OUT,
                            toPort = FlowPorts.LLM_REQUEST,
                            subTarget = "retry",
                        )
                        retryFlow.markWaiting("第 ${retries.coerceAtLeast(1)} 次退避重试 · $reason")
                        try {
                            withTraceFields({ put("step", step); put("attempt", retries); put("reason", reason) }) {
                                traceInterval("retry") { kotlinx.coroutines.delay(hookRetry.delayMs) }
                            }
                            retryFlow.finish(FlowPhase.OK, label = "开始重试")
                        } finally {
                            retryFlow.close()
                        }
                    }
                    continue
                }
                throw e
            }
        }
    }

    private suspend fun streamOnce(
        step: Int,
        messages: List<PromptMessage>,
        rewritten: List<PromptMessage>?,
        cur: ResolvedTurn,
        fallbackModelId: String? = null,
        preEvaluatedGate: com.mine.mio.core.domain.tool.RequestGateOutcome? = null,
        allowTools: Boolean = true,
    ): AgentStepResult {
        val curId = currentIdentity()
        val gate = preEvaluatedGate ?: hooks.evaluateRequest(
            step,
            fallbackModelId ?: cur.model.wireId,
            curId.sessionId,
            curId.assistantId,
            curId.runId,
        )
        gate.blockedReason?.let { blocked ->
            flowHub.emitInstant(
                from = FlowModules.PROMPT,
                to = FlowModules.GUARD,
                label = "请求被钩子阻断",
                phase = FlowPhase.DENY,
                sessionId = curId.sessionId,
                parentSessionId = curId.rootSessionId,
                runId = curId.runId ?: curId.replyId,
                fromPort = FlowPorts.BUS_OUT,
                toPort = FlowPorts.GUARD_HOOK,
                subTarget = "hook_block",
                detail = { blocked },
            )
            error("request 被阻断：$blocked")
        }
        // 步边界换模标记：与上一步模型不同 → 上报；若切到更小窗口模型且上下文已越线，先预压缩再发请求。
        val prevModel = lastModelId
        var activeMessages = messages
        var activeRewritten = rewritten
        if (prevModel != null && prevModel != cur.model.id) {
            if (ProbeGate.agentDebugOn) MineLog.w("Mio", "[换模] step=$step $prevModel → ${cur.model.id}")
            streamListener.onModelChanged(prevModel, cur.model.id)
            val notifyCompactError: suspend (String) -> Unit = { err ->
                hooks.notifyCompactError(
                    com.mine.mio.core.domain.tool.CompactErrorContext(
                        step = step,
                        messageCount = activeMessages.size,
                        error = err,
                        sessionId = curId.sessionId,
                        assistantId = curId.assistantId,
                        runId = curId.runId,
                    ),
                )
            }
            val shrunk = try {
                compactionPolicy.compactOnModelSwitch(
                    StepCompactionInput(
                        step = step,
                        messages = activeMessages,
                        turn = cur,
                        assistant = assistant,
                        sessionId = curId.sessionId,
                        onCompactError = notifyCompactError,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                notifyCompactError(t.message ?: t.javaClass.simpleName)
                MineLog.w("ChatAgentPorts", "换模预压缩异常，保留原消息继续", t)
                activeMessages
            }
            if (shrunk != activeMessages) {
                replyBudget.onHistoryRewritten()
                activeMessages = shrunk
                activeRewritten = shrunk
            }
        }
        lastModelId = cur.model.id
        comfyOffers = cur.comfyOffers
        offeredConfig = cur.sessionConfig
        val promptToolNames = cur.toolDefinitions.mapTo(hashSetOf()) { it.name }
        val offered = if (allowTools) cur.toolDefinitions else emptyList()
        offeredTools = offered.mapTo(hashSetOf()) { it.name }
        offeredParallelTools = offered.asSequence()
            .filter { it.effectiveExecutionMode() == com.mine.mio.core.model.ToolExecutionMode.PARALLEL }
            .map { it.name }.toSet()
        val outgoing = workspacePrompt?.render(activeMessages, promptToolNames, cur.windowTokens) ?: activeMessages
        val (effectiveTurn, request) = applyRequestOverrides(cur, outgoing, gate, fallbackModelId, resolveModelById, allowTools)
        lastModelId = effectiveTurn.model.id
        offeredMediaCapabilities = com.mine.mio.core.model.ModelMediaCapabilities(
            supportsImageInput = com.mine.mio.core.model.Modality.IMAGE in effectiveTurn.model.inputModalities,
            supportsVideoInput = effectiveTurn.provider.resolveVideoInput(effectiveTurn.model) != null,
            supportsAudioInput = com.mine.mio.core.model.Modality.AUDIO in effectiveTurn.model.inputModalities,
            modelDisplayName = effectiveTurn.model.displayName,
        )
        val replyBeforeRequest = CompressionBudget.replayTokens(parts)
        val roundStartMs = System.currentTimeMillis()
        val tracker = LlmStreamFlowTracker(
            flowHub = flowHub,
            sessionId = curId.sessionId,
            parentSessionId = curId.rootSessionId,
            runId = curId.runId ?: curId.replyId,
            modelLabel = effectiveTurn.model.displayName.ifBlank { effectiveTurn.model.wireId },
            providerType = effectiveTurn.provider.type.name.lowercase(),
            messageCount = outgoing.size,
            roundStartMs = roundStartMs,
        )
        val applier = RoundStreamApplier(
            parts = parts,
            stats = stats,
            onDelta = onDelta,
            streamListener = streamListener,
            onContent = { sawRoundContent = true; markStreamStarted() },
            geminiGrounding = request.nativeWebSearch == NativeWebSearch.GEMINI,
        )
        stats.onRoundStart(roundStartMs)
        emitLiveStats(stats, streamListener)
        try {
            chatStreamRepo.stream(request).collect { event ->
                applier.apply(event)
                tracker.onEvent(event, stats)
                if (event is com.mine.mio.core.model.ChatStreamEvent.Done) {
                    lastRoundUsage = event.usage
                    replyBudget.record(replyBeforeRequest, parts, event.usage)
                }
            }
            tracker.finishOk(applier.usage)
        } catch (e: CancellationException) {
            tracker.finishCancelled()
            throw e
        } catch (e: Throwable) {
            tracker.finishError(e)
            throw e
        } finally {
            tracker.close()
            // 取消/异常/正常收尾均先将 StringBuilder 热缓冲回填共享 parts 表，确保 persistPartial 零丢字。
            applier.flushToParts()
        }
        stats.onRoundEnd(System.currentTimeMillis())
        return AgentStepResult(
            text = applier.texts.joinToString(""),
            toolCalls = applier.toolCalls,
            usage = applier.usage,
            // 原样回传（Claude 工具回环要求块序与签名不得改写）；reasoning = 思考回传（提供商开关，OpenAI 消费）
            assistant = PromptMessage(
                role = "assistant",
                texts = applier.texts.joinToString("").takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList(),
                toolCalls = applier.toolCalls,
                nativeBlocks = applier.nativeBlocks,
                blockOrder = applier.blockOrder,
                reasoning = applier.thinking.toString().takeIf { it.isNotEmpty() && cur.provider.thinkingPassback } ?: "",
            ),
            rewritten = activeRewritten,
        )
    }

    override suspend fun executeTools(step: Int, calls: List<ToolCall>): AgentToolsResult {
        val curId = currentIdentity()
        val rid = curId.runId ?: curId.replyId
        val output = flowHub.withFlow(
            from = FlowModules.LLM,
            to = FlowModules.TOOLS,
            label = if (calls.size == 1) "调度工具 · ${calls[0].name}" else "并发调度 ${calls.size} 个工具",
            sessionId = curId.sessionId,
            parentSessionId = curId.rootSessionId,
            runId = rid,
            fromPort = FlowPorts.LLM_TOOL_CALL,
            toPort = FlowPorts.TOOLS_DISPATCH,
            subTarget = calls.firstOrNull()?.name,
        ) { handle ->
            val res = runToolRound(
                toolDispatcher = toolDispatcher,
                toolCalls = calls,
                identity = curId.copy(
                    comfyOffers = comfyOffers,
                    offeredToolNames = offeredTools,
                    workspaceConfig = offeredConfig ?: curId.workspaceConfig,
                    mediaCapabilities = offeredMediaCapabilities,
                ),
                parallelTools = offeredParallelTools,
                parts = parts,
                stats = stats,
                round = step,
                // 每个工具回填同时走消费方回调（子代理契约）与内核快照（UI 投影）
                onDelta = { p -> onDelta(p); streamListener.onPartsSnapshot(p) },
                onOutputReady = { streamListener.onOutputReady(artifacts = it) },
            )
            handle.finish(FlowPhase.OK, label = "工具批执行完成", bytes = res.resultChars.toLong(), count = calls.size.toLong())
            res
        }
        flowHub.emitInstant(
            from = FlowModules.TOOLS,
            to = FlowModules.PROMPT,
            label = "回灌 ${calls.size} 项工具结果",
            sessionId = curId.sessionId,
            parentSessionId = curId.rootSessionId,
            runId = rid,
            fromPort = FlowPorts.TOOLS_RESULT,
            toPort = FlowPorts.BUS_TOOL_RESULT,
            subTarget = "context.tool_result",
            bytes = output.resultChars.toLong(),
            count = calls.size.toLong(),
        )
        lastResultChars = output.resultChars
        emitLiveStats(stats, streamListener) // 工具用时已累计：表盘活体段跟上
        maybeCheckpoint()
        // 轮间等待指示：工具跑完即亮转圈，下一轮首 delta 熄灭
        onRoundAwaiting()
        streamListener.onRoundAwaiting() // 内核事实口与消费方回调并存
        return AgentToolsResult(output.messages, output.resultChars, output.outcomes)
    }

    private suspend fun maybeCheckpoint() {
        val save = onCheckpoint ?: return
        val snapshot = preparePartsForPersistence(finalParts(parts.toList()), false)
        if (snapshot.isEmpty() || snapshot == lastCheckpointedParts) return
        val appendFrom = if (
            lastCheckpointedParts.isNotEmpty() &&
            snapshot.size > lastCheckpointedParts.size &&
            snapshot.subList(0, lastCheckpointedParts.size) == lastCheckpointedParts
        ) lastCheckpointedParts.size else 0
        try {
            val cur = resolveTurn()
            save(
                snapshot,
                appendFrom,
                cur.model.id,
                stats.usage(),
                lastRoundUsage,
                persistenceStats().copy(interrupted = true),
                segmentStartedAt,
            )
            lastCheckpointedParts = snapshot
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            MineLog.w("ChatAgentPorts", "工具轮中途检查点落库失败，继续执行本轮", e)
        }
    }

    override suspend fun beforeNextStep(step: Int, messages: List<PromptMessage>): List<PromptMessage> {
        if (compactionPolicy === StepCompactionPolicy.Noop) return messages
        val cur = resolveTurn() // 预算窗口随当前模型走
        val curId = currentIdentity()
        val compactHook = hooks.beforeCompact(step, messages.size, curId.sessionId, curId.assistantId, curId.runId)
        val notifyCompactError: suspend (String) -> Unit = { err ->
            hooks.notifyCompactError(
                com.mine.mio.core.domain.tool.CompactErrorContext(
                    step = step,
                    messageCount = messages.size,
                    error = err,
                    sessionId = curId.sessionId,
                    assistantId = curId.assistantId,
                    runId = curId.runId,
                ),
            )
        }
        val shrunk = try {
            compactionPolicy.compactBeforeNextStep(
                StepCompactionInput(
                    step = step,
                    messages = messages,
                    turn = cur,
                    assistant = assistant,
                    sessionId = curId.sessionId,
                    lastUsage = lastRoundUsage,
                    newResultChars = lastResultChars,
                    additionalCompactInstruction = compactHook.additionalInstruction,
                    skipLlmCompact = compactHook.skipLlmCompact,
                    onCompactError = notifyCompactError,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            notifyCompactError(t.message ?: t.javaClass.simpleName)
            MineLog.w("ChatAgentPorts", "轮间压缩异常，保留原消息继续", t)
            messages
        }
        if (shrunk != messages) {
            flowHub.emitInstant(
                from = FlowModules.PROMPT,
                to = FlowModules.COMPACTION,
                label = "轮间压缩 ${messages.size} → ${shrunk.size} 条",
                sessionId = curId.sessionId,
                parentSessionId = curId.rootSessionId,
                runId = curId.runId ?: curId.replyId,
                fromPort = FlowPorts.BUS_OUT,
                toPort = FlowPorts.COMPACTION_FOLD,
                subTarget = "tool_loop_compact",
                count = shrunk.size.toLong(),
            )
            replyBudget.onHistoryRewritten()
            val reinjected = onCompacted?.invoke(step)
            if (reinjected != null) return shrunk + reinjected
        }
        return shrunk
    }

    override suspend fun finish(result: AgentRunResult) {
        val final = preparePartsForPersistence(finalParts(parts.toList()), true)
        if (final.none { it !is ChatMessagePart.Hook }) error("模型返回了空响应")
        val cur = resolveTurn() // 终局上报用实际收尾时的模型
        val curId = currentIdentity()
        flowHub.withFlow(
            from = FlowModules.LLM,
            to = FlowModules.STORAGE,
            label = "回复定稿落库",
            sessionId = curId.sessionId,
            parentSessionId = curId.rootSessionId,
            runId = curId.runId ?: curId.replyId,
            fromPort = FlowPorts.LLM_COMMIT,
            toPort = FlowPorts.STORAGE_MESSAGES,
            subTarget = "mio.db",
        ) {
            kotlinx.coroutines.withContext(com.mine.mio.core.domain.automation.CompletedReplySource(curId.runSource, curId.context)) {
                persist(final, cur.model.id, stats.usage(), lastRoundUsage, persistenceStats(), segmentStartedAt, System.currentTimeMillis())
            }
        }
    }

    // 分段收尾（立即插话）：把本段半截作为一条完整回答落库；本段为空时不报错（无内容可落，不判失败）。
    override suspend fun finishSegment(result: AgentRunResult) {
        val final = preparePartsForPersistence(finalParts(parts.toList()), false)
        if (final.isEmpty()) return
        val cur = resolveTurn()
        persist(final, cur.model.id, stats.usage(), lastRoundUsage, persistenceStats(), segmentStartedAt, System.currentTimeMillis())
    }

    override fun receiptContext(steer: PendingInput?): com.mine.mio.core.model.RunContext? {
        if (landInputs == null) return null
        val target = currentIdentity()
        if (steer != null && (!allowSteer || target.runtimeConfig != null)) return null
        return steer?.steerContext(target) ?: target.context
    }

    override suspend fun onStepInputs(inputs: List<PendingInput>): Boolean {
        val action = landInputs ?: return false
        if (receiptContext(inputs.lastOrNull { it.kind == PendingKind.STEER }) == null) return false
        if (!action(inputs)) return false
        assembledTurn = null
        parts.clear()
        stats.reset()
        segmentStartedAt = System.currentTimeMillis()
        lastCheckpointedParts = emptyList()
        streamStarted = false; sawRoundContent = false
        overflowHook?.reset()
        localImageOffloadHook?.reset(currentIdentity().runId ?: currentIdentity().sessionId)
        onSegmentReset()
        lastResultChars = 0
        lastRoundUsage = null; replyBudget.reset()
        return true
    }

    private fun markStreamStarted() {
        if (streamStarted) return
        streamStarted = true
        stats.onFirstToken(System.currentTimeMillis())
        onFirstToken()
        streamListener.onFirstToken() // 轮相位是内核事实
    }
}
