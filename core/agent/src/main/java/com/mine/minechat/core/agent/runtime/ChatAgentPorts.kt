package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.AgentPorts
import com.mine.minechat.core.agent.AgentRunResult
import com.mine.minechat.core.agent.AgentStepResult
import com.mine.minechat.core.agent.AgentToolsResult
import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.prompt.pipeline.SamplingParams
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.toolloop.ToolLoopBudget
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.BlockKind
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.GenerationStatsCollector
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.CancellationException

// AgentPorts 的聊天实现：把一次模型请求 / 一轮工具 / 轮间压缩 / 收尾落库接进 core:agent 的循环。
// 保存一次生成的上下文，是 per-generate 的临时对象而非单例；事件由循环发，这里不落事件。
class ChatAgentPorts(
    private val scope: GenerationScope?,
    private val assistant: Assistant,
    // 本轮生成身份（会话/锚/唤醒源/根会话）：快照进 ports，随每次工具派发下传——身份即数据。
    private val identity: com.mine.minechat.core.domain.tool.TurnIdentity,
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
    // 步边界插话段切换宿主动作（落 user 行 + 登记新段在飞态 + 换落库锚）；null = 不支持轮内注入。
    private val steerAction: (suspend (List<PendingInput>) -> Unit)? = null,
) : AgentPorts<List<ChatMessagePart>> {

    // 组装产物：采样快照 + 扁平消息表。
    data class AssembledPrompt(
        val sampling: SamplingParams?,
        val messages: List<PromptMessage>,
    )

    // ResolvedTurn 已拆至同包 ResolvedTurn.kt（守 300 硬门）。

    private var overflowRetried = false
    // 末轮真实 usage（persist 的 lastUsage 列与轮间预算共用）；由中断收尾读取。
    var lastRoundUsage: TokenUsage? = null
        private set
    // 当前段起点（插话段复位时刷新；persist 计时用）
    var segmentStartedAt = startedAt; private set
    private var sampling: SamplingParams? = null
    private var streamStarted = false
    private var sawRoundContent = false
    private var lastResultChars = 0
    // 上一步请求用的模型 id（步边界换模检测基线；null = 首步未定）
    private var lastModelId: String? = null

    override suspend fun assemble(step: Int, input: List<ChatMessagePart>): List<PromptMessage> {
        val assembled = assembler(input)
        sampling = assembled.sampling // 采样参数在此快照，供后续每步请求复用
        return assembled.messages
    }

    override suspend fun request(step: Int, messages: List<PromptMessage>): AgentStepResult {
        streamStarted = false
        sawRoundContent = false
        stats.onRoundStart(System.currentTimeMillis())
        var retries = 0
        while (true) {
            try {
                return streamOnce(step, messages, rewritten = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 溢出恢复：上下文超限且本轮零内容 → 清旧+压缩一次、原请求重试一次（每次生成只恢复一次）
                if (!overflowRetried && !sawRoundContent && ToolLoopBudget.isContextOverflow(e.message) && compactor != null) {
                    overflowRetried = true
                    if (ProbeGate.ON) MineLog.w("MineChat", "[工具循环预算] step=$step 上下文超限 → 清旧+压缩后重试一次")
                    val cur = resolveTurn()
                    val recovered = compactor.recoverFromOverflow(
                        messages.toMutableList(), assistant, cur.sessionConfig ?: SessionConfig.of(assistant),
                        cur.model.id, cur.windowTokens,
                    )
                    return streamOnce(step, recovered, rewritten = recovered)
                }
                // 瞬态梯度重试：429/5xx/网络瞬断按指数退避再来（最多 3 次）；
                // 已发出任何内容一律不重试（防半截内容与重试重复）。
                val decision = LlmRetryPolicy.classify(e, sawRoundContent, retries)
                if (decision is LlmRetryPolicy.Decision.Retry) {
                    retries++
                    if (ProbeGate.ON) MineLog.w("MineChat", "[重试] step=$step 第 $retries/${LlmRetryPolicy.MAX_RETRIES} 次（${e.message?.take(40)}），${decision.delayMs}ms 后重试")
                    kotlinx.coroutines.delay(decision.delayMs)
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
    ): AgentStepResult {
        val cur = resolveTurn() // 每步现取——中途改模型/配置/工具这一步就生效
        // 步边界换模标记：与上一步模型不同 → 上报（首步是回合基线，不上报）
        val prevModel = lastModelId
        if (prevModel != null && prevModel != cur.model.id) {
            if (ProbeGate.ON) MineLog.w("MineChat", "[换模] step=$step $prevModel → ${cur.model.id}")
            streamListener.onModelChanged(prevModel, cur.model.id)
        }
        lastModelId = cur.model.id
        val toolCalls = mutableListOf<ToolCall>()
        val nativeBlocks = mutableListOf<NativeBlock>()
        val roundTexts = mutableListOf<String>()
        // 本轮思考原文：思考回传开时随 in-loop assistant 消息发回（DeepSeek 系工具序列要求 reasoning_content）
        val roundThinking = StringBuilder()
        var blockOrder: List<BlockKind> = emptyList()
        var usage: TokenUsage? = null
        chatStreamRepo.stream(
            ChatStreamRequest(
                messages = messages,
                modelId = cur.model.wireId,
                provider = cur.provider,
                tools = cur.toolDefinitions,
                maxTokens = sampling?.maxTokens,
                // 采样：预设/管线采样在场优先（PRESET 路线 ST 语义）；否则模型级双件（null = 不进请求体）
                temperature = sampling?.temperature?.toFloat() ?: cur.model.temperature,
                topP = sampling?.topP?.toFloat() ?: cur.model.topP,
                extraBody = (cur.model.thinking ?: cur.provider.type.defaultThinking()).buildExtraBody(),
            ),
        ).collect { event ->
            when (event) {
                is ChatStreamEvent.ThinkingDelta -> {
                    markStreamStarted()
                    sawRoundContent = true
                    roundThinking.append(event.text)
                    appendPart(parts, ChatMessagePart.Thinking(event.text, createdAt = System.currentTimeMillis()))
                    onDelta(parts.toList())
                    streamListener.onThinkingDelta(event.text)
                    streamListener.onPartsSnapshot(parts.toList())
                }
                is ChatStreamEvent.TextDelta -> {
                    markStreamStarted()
                    sawRoundContent = true
                    roundTexts.add(event.text)
                    appendPart(parts, ChatMessagePart.Text(event.text))
                    onDelta(parts.toList())
                    streamListener.onTextDelta(event.text)
                    streamListener.onPartsSnapshot(parts.toList())
                }
                is ChatStreamEvent.ToolCallStart -> {
                    markStreamStarted()
                    sawRoundContent = true
                    closeOpenThinking(parts)
                    parts.add(ChatMessagePart.Tool(event.name, running = true))
                    onDelta(parts.toList())
                    streamListener.onToolCallStart(event.name, "")
                    // 工具占位帧必须进投影（否则工具行不出现、思考块计时不停）
                    streamListener.onPartsSnapshot(parts.toList())
                }
                is ChatStreamEvent.ToolCalls -> toolCalls.addAll(event.calls)
                is ChatStreamEvent.NativeBlockReceived -> {
                    nativeBlocks.add(event.block)
                    attachThinkingSignature(parts, event.block)
                }
                is ChatStreamEvent.ContentOrder -> blockOrder = event.kinds
                is ChatStreamEvent.Done -> {
                    usage = event.usage
                    event.usage?.let { stats.onUsage(it) }
                }
                // 带状态码抛出（LlmRetryPolicy 据此分类重试）
                is ChatStreamEvent.Failed -> throw LlmRetryPolicy.LlmRequestFailed(
                    event.statusCode, event.retryAfterMs, "生成失败：${event.message}",
                )
            }
        }
        stats.onRoundEnd(System.currentTimeMillis())
        lastRoundUsage = usage
        return AgentStepResult(
            text = roundTexts.joinToString(""),
            toolCalls = toolCalls,
            usage = usage,
            // 原样回传（Claude 工具回环要求块序与签名不得改写）；reasoning = 思考回传（提供商开关，OpenAI 消费）
            assistant = PromptMessage(
                role = "assistant",
                texts = roundTexts.joinToString("").takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList(),
                toolCalls = toolCalls,
                nativeBlocks = nativeBlocks,
                blockOrder = blockOrder,
                reasoning = roundThinking.toString().takeIf { it.isNotEmpty() && cur.provider.thinkingPassback } ?: "",
            ),
            rewritten = rewritten,
        )
    }

    override suspend fun executeTools(step: Int, calls: List<ToolCall>): AgentToolsResult {
        // 整块到达网关（无 ToolCallStart 占位流）：轮首补 running 占位，工具行从执行一开始就可见。
        // 流式占位已存在的网关跳过（乱补会造永久高亮孤儿行）。
        if (calls.isNotEmpty() && parts.none { it is ChatMessagePart.Tool && it.running }) {
            closeOpenThinking(parts)
            calls.forEach { call -> parts.add(ChatMessagePart.Tool(call.name, running = true)) }
            streamListener.onPartsSnapshot(parts.toList())
        }
        val output = runToolRound(
            toolDispatcher = toolDispatcher,
            toolCalls = calls,
            identity = identity,
            parts = parts,
            stats = stats,
            round = step,
            // 每个工具回填同时走消费方回调（子代理契约）与内核快照（UI 投影）
            onDelta = { p -> onDelta(p); streamListener.onPartsSnapshot(p) },
        )
        lastResultChars = output.resultChars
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
            sessionConfig = cur.sessionConfig ?: SessionConfig.of(assistant),
            chatModelId = cur.model.id,
            round = step,
        )
    }

    override suspend fun finish(result: AgentRunResult) {
        val final = finalParts(parts.toList())
        if (final.isEmpty()) error("模型返回了空响应")
        val cur = resolveTurn() // 终局上报用实际收尾时的模型
        persist(final, cur.model.id, stats.usage(), lastRoundUsage, stats.stats(), segmentStartedAt, System.currentTimeMillis())
    }

    // 分段收尾（立即插话）：把本段半截作为一条完整回答落库；本段为空时不报错（无内容可落，不判失败）。
    override suspend fun finishSegment(result: AgentRunResult) {
        val final = finalParts(parts.toList())
        if (final.isEmpty()) return
        val cur = resolveTurn()
        persist(final, cur.model.id, stats.usage(), lastRoundUsage, stats.stats(), segmentStartedAt, System.currentTimeMillis())
    }

    // 步边界领到插话：宿主动作后段状态复位（新段从零累积）；无动作器 = 不支持（循环回退收段语义）。
    override suspend fun onSteerClaimed(steers: List<PendingInput>): Boolean {
        val action = steerAction ?: return false
        action(steers)
        parts.clear()
        stats.reset()
        segmentStartedAt = System.currentTimeMillis()
        streamStarted = false; sawRoundContent = false
        overflowRetried = false; lastResultChars = 0
        lastRoundUsage = null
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