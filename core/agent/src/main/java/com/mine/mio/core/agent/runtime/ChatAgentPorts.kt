package com.mine.mio.core.agent.runtime

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentPorts
import com.mine.mio.core.agent.AgentRunResult
import com.mine.mio.core.agent.AgentStepResult
import com.mine.mio.core.agent.AgentToolsResult
import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.PendingKind
import com.mine.mio.core.agent.steerContext
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.CompactErrorContext
import com.mine.mio.core.domain.tool.RequestGateOutcome
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.domain.workspace.WorkspacePrompt
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowPorts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

// AgentPorts 的聊天实现：把一次模型请求 / 一轮工具 / 轮间压缩 / 收尾落库接进 core:agent 的循环。
// 保存一次生成的上下文，是 per-generate 的临时对象而非单例；事件由循环发，这里不落事件。
class ChatAgentPorts(
    private val assistant: Assistant,
    // 本轮生成身份（会话/锚/唤醒源/根会话）：快照进 ports，随每次工具派发下传——身份即数据。
    private val identity: TurnIdentity,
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
    private val currentIdentity: () -> TurnIdentity = { identity },
    private val allowSteer: Boolean = true,
    private val hooks: AgentHookBus = AgentHookBus.EMPTY,
    private val onCompacted: (suspend (Int) -> PromptMessage?)? = null,
    private val prefixRevisionProvider: (suspend () -> Any?)? = null,
    private val resolveModelById: (suspend (String) -> Pair<ModelInfo, Provider>?)? = null,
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
        val workspace: WorkspacePrompt? = null,
        val resolved: ResolvedTurn? = null,
    )

    private val overflowHook = if (includeOverflowRecoveryHook) compactor?.let { OverflowRecoveryHook(it, assistant, resolveTurn) } else null
    private val localImageOffloadHook = if (includeDefaultRecoveryHooks) ImageOffloadRecoveryHook() else null
    private val localRetryHook = if (includeDefaultRecoveryHooks) DefaultLlmRetryHook() else null
    private val effectiveErrorHooks = AgentHookBus.composite(
        hooks,
        AgentHookBus(listOfNotNull(overflowHook, localImageOffloadHook, localRetryHook)),
    )
    private val replyBudget = ReplyBudgetTracker()
    private val requestState = ChatAgentRequestState(parts, stats, replyBudget)
    private val requestExecutor = ChatAgentRequestExecutor(
        assistant = assistant,
        state = requestState,
        resolveTurn = resolveTurn,
        chatStreamRepo = chatStreamRepo,
        onDelta = onDelta,
        onFirstToken = onFirstToken,
        streamListener = streamListener,
        currentIdentity = currentIdentity,
        hooks = hooks,
        effectiveErrorHooks = effectiveErrorHooks,
        resolveModelById = resolveModelById,
        compactionPolicy = compactionPolicy,
        flowHub = flowHub,
    )

    // 末轮真实 usage（persist 的 lastUsage 列与轮间预算共用）；由中断收尾读取。
    val lastRoundUsage: TokenUsage? get() = requestState.lastRoundUsage
    fun persistenceStats(): GenerationStats = replyBudget.snapshot(stats.stats())
    // 当前段起点（插话段复位时刷新；persist 计时用）
    var segmentStartedAt = startedAt; private set
    // 上次检查点已落库的只读分片快照，用于计算增量追加起始下标（appendFromIndex）
    private var lastCheckpointedParts: List<ChatMessagePart> = emptyList()
    private var lastResultChars = 0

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
            requestState.workspacePrompt = assembled.workspace
            requestState.assembledTurn = assembled.resolved
            handle.finish(FlowPhase.OK, label = "上下文组装完成", count = assembled.messages.size.toLong())
            assembled.messages
        }
    }

    override suspend fun prefixRevision(): Any? = prefixRevisionProvider?.invoke()

    override suspend fun request(step: Int, messages: List<PromptMessage>, keepTailMessages: Int): AgentStepResult =
        requestExecutor.runRequest(step, messages, keepTailMessages, null, allowTools = true)

    override suspend fun request(
        step: Int,
        messages: List<PromptMessage>,
        keepTailMessages: Int,
        requestGate: RequestGateOutcome?,
    ): AgentStepResult = requestExecutor.runRequest(step, messages, keepTailMessages, requestGate, allowTools = true)

    override suspend fun requestFinalSummary(step: Int, messages: List<PromptMessage>): AgentStepResult =
        requestExecutor.runRequest(step, messages, 0, null, allowTools = false)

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
                    comfyOffers = requestState.comfyOffers,
                    offeredToolNames = requestState.offeredTools,
                    workspaceConfig = requestState.offeredConfig ?: curId.workspaceConfig,
                    mediaCapabilities = requestState.offeredMediaCapabilities,
                ),
                parallelTools = requestState.offeredParallelTools,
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

    private suspend fun resolvePersistenceModelId(): String =
        requestState.lastModelId ?: resolveTurn().model.id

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
            val modelId = resolvePersistenceModelId()
            save(
                snapshot,
                appendFrom,
                modelId,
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
                CompactErrorContext(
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
        val modelId = resolvePersistenceModelId() // 优先落盘真实执行的模型 id（含切模/回退）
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
            withContext(com.mine.mio.core.domain.automation.CompletedReplySource(curId.runSource, curId.context)) {
                persist(final, modelId, stats.usage(), lastRoundUsage, persistenceStats(), segmentStartedAt, System.currentTimeMillis())
            }
        }
    }

    // 分段收尾（立即插话）：把本段半截作为一条完整回答落库；本段为空时不报错（无内容可落，不判失败）。
    override suspend fun finishSegment(result: AgentRunResult) {
        val final = preparePartsForPersistence(finalParts(parts.toList()), false)
        if (final.isEmpty()) return
        val modelId = resolvePersistenceModelId()
        persist(final, modelId, stats.usage(), lastRoundUsage, persistenceStats(), segmentStartedAt, System.currentTimeMillis())
    }

    override fun receiptContext(steer: PendingInput?): RunContext? {
        if (landInputs == null) return null
        val target = currentIdentity()
        if (steer != null && (!allowSteer || target.runtimeConfig != null)) return null
        return steer?.steerContext(target) ?: target.context
    }

    override suspend fun onStepInputs(inputs: List<PendingInput>): Boolean {
        val action = landInputs ?: return false
        if (receiptContext(inputs.lastOrNull { it.kind == PendingKind.STEER }) == null) return false
        if (!action(inputs)) return false
        requestState.resetForNewSegment()
        segmentStartedAt = System.currentTimeMillis()
        lastCheckpointedParts = emptyList()
        overflowHook?.reset()
        localImageOffloadHook?.reset(currentIdentity().runId ?: currentIdentity().sessionId)
        onSegmentReset()
        lastResultChars = 0
        return true
    }
}
