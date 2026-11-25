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
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.WEB_SEARCH_TOOL_ID
import com.mine.mio.core.model.ToolSource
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
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import kotlinx.coroutines.CancellationException
import com.mine.mio.core.domain.session.withTraceFields
import com.mine.mio.core.domain.session.traceInterval
import kotlinx.serialization.json.put

// AgentPorts 的聊天实现：把一次模型请求 / 一轮工具 / 轮间压缩 / 收尾落库接进 core:agent 的循环。
// 保存一次生成的上下文，是 per-generate 的临时对象而非单例；事件由循环发，这里不落事件。
class ChatAgentPorts(
    private val scope: GenerationScope?,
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
    // 流式事件上报口（内核转发到 Flow<KernelEvent>）；默认零成本。
    private val streamListener: AgentLoopListener = AgentLoopListener.None,
    private val landInputs: (suspend (List<PendingInput>) -> Boolean)? = null,
    private val currentIdentity: () -> com.mine.mio.core.domain.tool.TurnIdentity = { identity },
    private val allowSteer: Boolean = true,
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
    private var offeredWebSearch: Set<String> = emptySet()
    private var overflowRetried = false
    // 末轮真实 usage（persist 的 lastUsage 列与轮间预算共用）；由中断收尾读取。
    var lastRoundUsage: TokenUsage? = null
        private set
    private val replyBudget = ReplyBudgetTracker()
    fun persistenceStats(): GenerationStats = replyBudget.snapshot(stats.stats())
    // 当前段起点（插话段复位时刷新；persist 计时用）
    var segmentStartedAt = startedAt; private set
    private var workspacePrompt: com.mine.mio.core.domain.workspace.WorkspacePrompt? = null
    private var streamStarted = false
    private var sawRoundContent = false
    private var lastResultChars = 0
    // 上一步请求用的模型 id（步边界换模检测基线；null = 首步未定）
    private var lastModelId: String? = null
    private var assembledTurn: ResolvedTurn? = null

    override suspend fun assemble(step: Int, input: List<ChatMessagePart>): List<PromptMessage> {
        val assembled = assembler(input)
        workspacePrompt = assembled.workspace
        assembledTurn = assembled.resolved
        return assembled.messages
    }

    override suspend fun request(step: Int, messages: List<PromptMessage>, keepTailMessages: Int): AgentStepResult {
        streamStarted = false
        sawRoundContent = false
        var prepared = assembledTurn
        assembledTurn = null
        var retries = 0
        var attempt = 0
        while (true) {
            try {
                val number = ++attempt
                return withTraceFields({ put("step", step); put("attempt", number) }) { streamOnce(step, messages, null, prepared ?: resolveTurn()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 溢出恢复：上下文超限且本轮零内容 → 清旧+压缩一次、原请求重试一次（每次生成只恢复一次）
                if (!overflowRetried && !sawRoundContent && ToolLoopBudget.isContextOverflow(e.message) && compactor != null) {
                    overflowRetried = true
                    if (ProbeGate.ON) MineLog.w("Mio", "[工具循环预算] step=$step 上下文超限 → 清旧+压缩后重试一次")
                    val cur = resolveTurn()
                    // 本步首次交付的必需报告要原样进入一次成功的父模型请求。
                    val tailStart = messages.size - keepTailMessages
                    val recovered = compactor.recoverFromOverflow(
                        messages.subList(0, tailStart).toMutableList(), assistant, AgentConfigResolver.sessionSnapshot(cur.sessionConfig, assistant),
                        cur.model.id, cur.windowTokens,
                    )
                    if (keepTailMessages > 0) recovered.addAll(messages.subList(tailStart, messages.size))
                    if (recovered != messages) replyBudget.onHistoryRewritten()
                    return withTraceFields({ put("step", step); put("attempt", attempt + 1) }) { streamOnce(step, recovered, recovered, cur) }
                }
                // 瞬态梯度重试：429/5xx/网络瞬断按指数退避再来（最多 3 次）；
                // 已发出任何内容一律不重试（防半截内容与重试重复）。
                val decision = LlmRetryPolicy.classify(e, sawRoundContent, retries)
                if (decision is LlmRetryPolicy.Decision.Retry) {
                    retries++
                    prepared = null
                    val reason = LlmRetryPolicy.reasonOf(e)
                    if (ProbeGate.ON) MineLog.w("Mio", "[重试] step=$step 第 $retries/${LlmRetryPolicy.MAX_RETRIES} 次（$reason），${decision.delayMs}ms 后重试")
                    // 重试是事实、不是内部细节：上报内核，UI 在转圈旁显次数与原因（本轮相位不动，仍是等首字）
                    streamListener.onRetry(retries, LlmRetryPolicy.MAX_RETRIES, reason, decision.delayMs)
                    withTraceFields({ put("step", step); put("attempt", retries); put("reason", reason) }) {
                        traceInterval("retry") { kotlinx.coroutines.delay(decision.delayMs) }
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
    ): AgentStepResult {
        // 步边界换模标记：与上一步模型不同 → 上报（首步是回合基线，不上报）
        val prevModel = lastModelId
        if (prevModel != null && prevModel != cur.model.id) {
            if (ProbeGate.ON) MineLog.w("Mio", "[换模] step=$step $prevModel → ${cur.model.id}")
            streamListener.onModelChanged(prevModel, cur.model.id)
        }
        lastModelId = cur.model.id
        comfyOffers = cur.toolDefinitions.mapNotNull { def -> def.comfyOffer?.let { def.name to it } }.toMap()
        offeredConfig = cur.sessionConfig
        offeredTools = cur.toolDefinitions.mapTo(hashSetOf()) { it.name }
        offeredWebSearch = cur.toolDefinitions.asSequence()
            .filter { it.source == ToolSource.LOCAL && it.group == WEB_SEARCH_TOOL_ID }
            .map { it.name }.toSet()
        val outgoing = workspacePrompt?.render(messages, offeredTools.orEmpty(), cur.windowTokens) ?: messages
        val request = cur.model.chatRequest(cur.provider, outgoing, cur.toolDefinitions)
        val replyBeforeRequest = CompressionBudget.replayTokens(parts)
        val applier = RoundStreamApplier(
            parts = parts,
            stats = stats,
            onDelta = onDelta,
            streamListener = streamListener,
            onContent = { sawRoundContent = true; markStreamStarted() },
            geminiGrounding = request.nativeWebSearch == NativeWebSearch.GEMINI,
        )
        check(identity.workspace?.files?.isCurrent() != false) { "工作目录或授权已变更，请重新发起运行。" }
        stats.onRoundStart(System.currentTimeMillis())
        emitLiveStats(stats, streamListener)
        chatStreamRepo.stream(request).collect { event ->
            applier.apply(event)
            if (event is com.mine.mio.core.model.ChatStreamEvent.Done) {
                lastRoundUsage = event.usage
                replyBudget.record(replyBeforeRequest, parts, event.usage)
            }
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
            rewritten = rewritten,
        )
    }

    override suspend fun executeTools(step: Int, calls: List<ToolCall>): AgentToolsResult {
        val output = runToolRound(
            toolDispatcher = toolDispatcher,
            toolCalls = calls,
            identity = currentIdentity().copy(comfyOffers = comfyOffers, offeredToolNames = offeredTools, workspaceConfig = offeredConfig ?: currentIdentity().workspaceConfig),
            configuredReads = offeredWebSearch,
            parts = parts,
            stats = stats,
            round = step,
            // 每个工具回填同时走消费方回调（子代理契约）与内核快照（UI 投影）
            onDelta = { p -> onDelta(p); streamListener.onPartsSnapshot(p) },
            onOutputReady = { streamListener.onOutputReady(artifacts = it) },
        )
        lastResultChars = output.resultChars
        emitLiveStats(stats, streamListener) // 工具用时已累计：表盘活体段跟上
        // 轮间等待指示：工具跑完即亮转圈，下一轮首 delta 熄灭
        onRoundAwaiting()
        streamListener.onRoundAwaiting() // 内核事实口与消费方回调并存
        return AgentToolsResult(output.messages, output.resultChars, output.outcomes)
    }

    override suspend fun beforeNextStep(step: Int, messages: List<PromptMessage>): List<PromptMessage> {
        // 轮间预算：工具结果回填后、下一轮请求前（清旧 → 仍越线则压缩，语义收口在 compactor 内）
        val engine = compactor ?: return messages
        val cur = resolveTurn() // 预算窗口随当前模型走
        return engine.shrinkIfNeeded(
            messages = messages.toMutableList(),
            lastUsage = lastRoundUsage,
            newResultChars = lastResultChars,
            toolDefsChars = cur.toolDefsChars,
            windowTokens = cur.windowTokens,
            assistant = assistant,
            sessionConfig = AgentConfigResolver.sessionSnapshot(cur.sessionConfig, assistant),
            chatModelId = cur.model.id,
            round = step,
        ).also { if (it != messages) replyBudget.onHistoryRewritten() }
    }

    override suspend fun finish(result: AgentRunResult) {
        val final = com.mine.mio.core.domain.prompt.memory.StorySceneMemory.forPersistence(finalParts(parts.toList()), completed = true)
        if (final.isEmpty()) error("模型返回了空响应")
        val cur = resolveTurn() // 终局上报用实际收尾时的模型
        kotlinx.coroutines.withContext(com.mine.mio.core.domain.automation.CompletedReplySource(currentIdentity().runSource, currentIdentity().context)) {
            persist(final, cur.model.id, stats.usage(), lastRoundUsage, persistenceStats(), segmentStartedAt, System.currentTimeMillis())
        }
    }

    // 分段收尾（立即插话）：把本段半截作为一条完整回答落库；本段为空时不报错（无内容可落，不判失败）。
    override suspend fun finishSegment(result: AgentRunResult) {
        val final = com.mine.mio.core.domain.prompt.memory.StorySceneMemory.forPersistence(finalParts(parts.toList()), completed = false)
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
        streamStarted = false; sawRoundContent = false
        overflowRetried = false; lastResultChars = 0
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
