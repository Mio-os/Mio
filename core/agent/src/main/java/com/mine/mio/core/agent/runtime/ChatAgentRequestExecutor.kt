package com.mine.mio.core.agent.runtime

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentStepResult
import com.mine.mio.core.comfy.ComfyOffer
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.session.traceInterval
import com.mine.mio.core.domain.session.withTraceFields
import com.mine.mio.core.domain.task.CompressionBudget
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.CompactErrorContext
import com.mine.mio.core.domain.tool.RequestErrorContext
import com.mine.mio.core.domain.tool.RequestErrorDecision
import com.mine.mio.core.domain.tool.RequestGateOutcome
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.workspace.WorkspacePrompt
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelMediaCapabilities
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowPorts
import com.mine.mio.core.model.canonicalProviderOrigin
import com.mine.mio.core.model.resolveVideoInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.put

// 单次生成内跨步共享的请求执行态（由 ChatAgentPorts 与 ChatAgentRequestExecutor 共用）。
internal class ChatAgentRequestState(
    val parts: MutableList<ChatMessagePart>,
    val stats: GenerationStatsCollector,
    val replyBudget: ReplyBudgetTracker,
) {
    var comfyOffers: Map<String, ComfyOffer> = emptyMap()
    var offeredConfig: SessionConfig? = null
    var offeredTools: Set<String>? = null
    var offeredParallelTools: Set<String> = emptySet()
    var offeredMediaCapabilities: ModelMediaCapabilities? = null
    var lastRoundUsage: TokenUsage? = null
    var workspacePrompt: WorkspacePrompt? = null
    var streamStarted: Boolean = false
    var sawRoundContent: Boolean = false
    // 上一步真实发出的模型 id（步边界换模检测与落库归属真源；null = 尚未发出过请求）
    var lastModelId: String? = null
    var assembledTurn: ResolvedTurn? = null

    fun resetRoundProgress() {
        streamStarted = false
        sawRoundContent = false
    }

    fun resetForNewSegment() {
        assembledTurn = null
        parts.clear()
        stats.reset()
        resetRoundProgress()
        lastRoundUsage = null
        replyBudget.reset()
    }
}

// 从 ChatAgentPorts 抽离的请求重试、钩子覆写与单轮流式执行编排器：
// - 严格先解析 effectiveTurn（含 request.before 覆盖与 fallbackModelId），再基于 effectiveTurn 做换模预压缩、窗口裁剪与工具声明；
// - 强制思考回传开关对齐 effectiveTurn.provider.thinkingPassback；
// - 每次尝试前快照 parts，重试前原子回滚并复位 sawRoundContent/streamStarted，杜绝半截残字拼到第 2 次响应；
// - 重试循环受 MAX_TOTAL_ATTEMPTS 硬顶保护，防止插件持续返回 consumeTransientAttempt=false 造成死循环计费。
internal class ChatAgentRequestExecutor(
    private val assistant: Assistant,
    private val state: ChatAgentRequestState,
    private val resolveTurn: suspend () -> ResolvedTurn,
    private val chatStreamRepo: ChatStreamRepository,
    private val onDelta: (List<ChatMessagePart>) -> Unit,
    private val onFirstToken: () -> Unit,
    private val streamListener: AgentLoopListener,
    private val currentIdentity: () -> TurnIdentity,
    private val hooks: AgentHookBus,
    private val effectiveErrorHooks: AgentHookBus,
    private val resolveModelById: (suspend (String) -> Pair<ModelInfo, Provider>?)?,
    private val compactionPolicy: StepCompactionPolicy,
    private val flowHub: FlowTelemetryHub,
) {

    suspend fun runRequest(
        step: Int,
        messages: List<PromptMessage>,
        keepTailMessages: Int,
        requestGate: RequestGateOutcome?,
        allowTools: Boolean,
    ): AgentStepResult {
        state.resetRoundProgress()
        var prepared = state.assembledTurn
        state.assembledTurn = null
        var activeMessages = messages
        var activeRewritten: List<PromptMessage>? = null
        var fallbackModelId: String? = null
        var retries = 0
        var attempt = 0
        while (true) {
            val partsBeforeAttempt = state.parts.toList()
            try {
                val number = ++attempt
                val preEvaluatedGate = if (number == 1 && fallbackModelId == null) requestGate else null
                return withTraceFields({ put("step", step); put("attempt", number) }) {
                    streamOnce(
                        step = step,
                        messages = activeMessages,
                        rewritten = activeRewritten,
                        cur = prepared ?: resolveTurn(),
                        fallbackModelId = fallbackModelId,
                        preEvaluatedGate = preEvaluatedGate,
                        allowTools = allowTools,
                        onModelSwitchCompacted = { compacted ->
                            activeMessages = compacted
                            activeRewritten = compacted
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 统一请求错误恢复链：先走外部插件（高优先级），再兜底内置溢出压缩 / 图片卸载 / 瞬态重试。
                val curId = currentIdentity()
                val hookRetry = effectiveErrorHooks.requestError(
                    RequestErrorContext(
                        step = step,
                        modelId = fallbackModelId ?: state.lastModelId,
                        error = e,
                        attempt = retries + 1,
                        sawContent = state.sawRoundContent,
                        messages = activeMessages,
                        keepTailMessages = keepTailMessages,
                        sessionId = curId.sessionId,
                        assistantId = curId.assistantId,
                        runId = curId.runId,
                    ),
                )
                if (hookRetry !is RequestErrorDecision.Retry) throw e
                if (attempt >= MAX_TOTAL_ATTEMPTS) {
                    MineLog.w(
                        TAG,
                        "请求重试达到硬上限 ($MAX_TOTAL_ATTEMPTS 次)，中止继续重试 (step=$step, model=${fallbackModelId ?: state.lastModelId})",
                    )
                    throw e
                }
                rollbackFailedAttempt(partsBeforeAttempt)
                if (hookRetry.consumeTransientAttempt) retries++
                hookRetry.rewrittenMessages?.let {
                    activeMessages = it
                    activeRewritten = it
                    state.replyBudget.onHistoryRewritten()
                }
                hookRetry.fallbackModelId?.takeIf { it.isNotBlank() }?.let { fallbackModelId = it }
                prepared = null
                notifyAndDelayRetry(step, retries, hookRetry, e, curId)
            }
        }
    }

    private fun rollbackFailedAttempt(partsBeforeAttempt: List<ChatMessagePart>) {
        if (state.parts != partsBeforeAttempt) {
            state.parts.clear()
            state.parts.addAll(partsBeforeAttempt)
            val snapshot = state.parts.toList()
            onDelta(snapshot)
            streamListener.onPartsSnapshot(snapshot)
        }
        state.resetRoundProgress()
    }

    private suspend fun notifyAndDelayRetry(
        step: Int,
        retries: Int,
        decision: RequestErrorDecision.Retry,
        error: Throwable,
        curId: TurnIdentity,
    ) {
        val reason = decision.reason ?: LlmRetryPolicy.reasonOf(error)
        if (decision.consumeTransientAttempt || decision.delayMs > 0L || decision.fallbackModelId != null) {
            if (ProbeGate.agentDebugOn) {
                MineLog.w(
                    "Mio",
                    "[重试] step=$step 第 ${retries.coerceAtLeast(1)}/${LlmRetryPolicy.MAX_RETRIES.coerceAtLeast(retries)} 次（$reason），${decision.delayMs}ms 后重试",
                )
            }
            streamListener.onRetry(
                retries.coerceAtLeast(1),
                LlmRetryPolicy.MAX_RETRIES.coerceAtLeast(retries),
                reason,
                decision.delayMs,
            )
        }
        if (decision.delayMs <= 0L) return
        val retryFlow = flowHub.begin(
            from = FlowModules.PROMPT,
            to = FlowModules.LLM,
            label = "等待重试 (${decision.delayMs}ms)",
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
                traceInterval("retry") { delay(decision.delayMs) }
            }
            retryFlow.finish(FlowPhase.OK, label = "开始重试")
        } finally {
            retryFlow.close()
        }
    }

    private suspend fun streamOnce(
        step: Int,
        messages: List<PromptMessage>,
        rewritten: List<PromptMessage>?,
        cur: ResolvedTurn,
        fallbackModelId: String?,
        preEvaluatedGate: RequestGateOutcome?,
        allowTools: Boolean,
        onModelSwitchCompacted: (List<PromptMessage>) -> Unit,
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
            emitBlockedFlow(curId, blocked)
            error("request 被阻断：$blocked")
        }
        // 先解析真实生效模型/服务商（含 request.before 覆盖与 fallbackModelId），再执行换模预压缩、窗口预算与工具绑定。
        val effectiveTurn = resolveEffectiveTurn(cur, gate, fallbackModelId, resolveModelById)
        val prevModel = state.lastModelId
        var activeMessages = messages
        var activeRewritten = rewritten
        if (prevModel != null && prevModel != effectiveTurn.model.id) {
            if (ProbeGate.agentDebugOn) MineLog.w("Mio", "[换模] step=$step $prevModel → ${effectiveTurn.model.id}")
            streamListener.onModelChanged(prevModel, effectiveTurn.model.id)
            val shrunk = compactOnModelSwitchSafe(step, activeMessages, effectiveTurn, curId)
            if (shrunk != activeMessages) {
                state.replyBudget.onHistoryRewritten()
                activeMessages = shrunk
                activeRewritten = shrunk
                onModelSwitchCompacted(shrunk)
            }
        }
        state.lastModelId = effectiveTurn.model.id
        state.comfyOffers = effectiveTurn.comfyOffers
        state.offeredConfig = effectiveTurn.sessionConfig
        val promptToolNames = effectiveTurn.toolDefinitions.mapTo(hashSetOf()) { it.name }
        val offered = if (allowTools) effectiveTurn.toolDefinitions else emptyList()
        state.offeredTools = offered.mapTo(hashSetOf()) { it.name }
        state.offeredParallelTools = offered.asSequence()
            .filter { it.effectiveExecutionMode() == ToolExecutionMode.PARALLEL }
            .map { it.name }
            .toSet()
        state.offeredMediaCapabilities = ModelMediaCapabilities(
            supportsImageInput = Modality.IMAGE in effectiveTurn.model.inputModalities,
            supportsVideoInput = effectiveTurn.provider.resolveVideoInput(effectiveTurn.model) != null,
            supportsAudioInput = Modality.AUDIO in effectiveTurn.model.inputModalities,
            modelDisplayName = effectiveTurn.model.displayName,
        )
        val outgoing = state.workspacePrompt?.render(activeMessages, promptToolNames, effectiveTurn.windowTokens)
            ?: activeMessages
        val request = buildOverriddenChatRequest(effectiveTurn, outgoing, gate, allowTools)
        val replyBeforeRequest = CompressionBudget.replayTokens(state.parts)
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
            parts = state.parts,
            stats = state.stats,
            onDelta = onDelta,
            streamListener = streamListener,
            onContent = { state.sawRoundContent = true; markStreamStarted() },
            geminiGrounding = request.nativeWebSearch == NativeWebSearch.GEMINI,
            originProtocol = effectiveTurn.provider.type,
            originProviderId = canonicalProviderOrigin(effectiveTurn.provider.id, effectiveTurn.provider.baseUrl),
            originModelId = effectiveTurn.model.wireId,
        )
        state.stats.onRoundStart(roundStartMs)
        emitLiveStats(state.stats, streamListener)
        try {
            chatStreamRepo.stream(request).collect { event ->
                applier.apply(event)
                tracker.onEvent(event, state.stats)
                if (event is ChatStreamEvent.Done) {
                    state.lastRoundUsage = event.usage
                    state.replyBudget.record(replyBeforeRequest, state.parts, event.usage)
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
        state.stats.onRoundEnd(System.currentTimeMillis())
        return AgentStepResult(
            text = applier.texts.joinToString(""),
            toolCalls = applier.toolCalls,
            usage = applier.usage,
            // 原样回传（Claude 工具回环要求块序与签名不得改写）；reasoning = 思考回传（严格对齐 effectiveTurn.provider）
            assistant = PromptMessage(
                role = "assistant",
                texts = applier.texts.joinToString("").takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList(),
                toolCalls = applier.toolCalls,
                nativeBlocks = applier.nativeBlocks,
                blockOrder = applier.blockOrder,
                reasoning = applier.thinking.toString()
                    .takeIf { it.isNotEmpty() && effectiveTurn.provider.thinkingPassback } ?: "",
            ),
            rewritten = activeRewritten,
        )
    }

    private suspend fun compactOnModelSwitchSafe(
        step: Int,
        activeMessages: List<PromptMessage>,
        effectiveTurn: ResolvedTurn,
        curId: TurnIdentity,
    ): List<PromptMessage> {
        val notifyCompactError: suspend (String) -> Unit = { err ->
            hooks.notifyCompactError(
                CompactErrorContext(
                    step = step,
                    messageCount = activeMessages.size,
                    error = err,
                    sessionId = curId.sessionId,
                    assistantId = curId.assistantId,
                    runId = curId.runId,
                ),
            )
        }
        return try {
            compactionPolicy.compactOnModelSwitch(
                StepCompactionInput(
                    step = step,
                    messages = activeMessages,
                    turn = effectiveTurn,
                    assistant = assistant,
                    sessionId = curId.sessionId,
                    onCompactError = notifyCompactError,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            notifyCompactError(t.message ?: t.javaClass.simpleName)
            MineLog.w(TAG, "换模预压缩异常，保留原消息继续", t)
            activeMessages
        }
    }

    private fun emitBlockedFlow(curId: TurnIdentity, blocked: String) {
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
    }

    private fun markStreamStarted() {
        if (state.streamStarted) return
        state.streamStarted = true
        state.stats.onFirstToken(System.currentTimeMillis())
        onFirstToken()
        streamListener.onFirstToken() // 轮相位是内核事实
    }

    companion object {
        private const val TAG = "ChatAgentRequestExecutor"
        internal const val MAX_TOTAL_ATTEMPTS = 10
    }
}
