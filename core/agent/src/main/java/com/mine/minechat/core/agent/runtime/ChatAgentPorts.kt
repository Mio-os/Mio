package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.agent.AgentPorts
import com.mine.minechat.core.agent.AgentRunResult
import com.mine.minechat.core.agent.AgentStepResult
import com.mine.minechat.core.agent.AgentToolsResult
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.prompt.pipeline.SamplingParams
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.task.TaskModelResolver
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
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.CancellationException

/**
 * `AgentPorts` 的聊天实现（M1）：把「一次模型请求 / 一轮工具 / 轮间压缩 / 收尾落库」接进 `core:agent` 的循环。
 *
 * 保存的是**一次生成的上下文**（模型、工具声明、parts、统计、回调），因此是 per-generate 的临时对象而非单例。
 * 行为逐条对齐旧 `ChatGenerationRunner` 的 while 循环；差异只有一处：**事件由循环发**，这里不再落事件。
 */
class ChatAgentPorts(
    private val scope: GenerationScope?,
    private val assistant: Assistant,
    /** P8 订阅：逐请求解析——每步现取（模型+服务商+会话配置+工具表），中途改 session 行下一步立刻生效。 */
    private val resolveTurn: suspend () -> ResolvedTurn,
    /**
     * 组装一步的请求（ST 管线在**消费者**侧：这里只收结果，不认识 `ChatPromptAssembler`）。
     *
     * 这样切分的理由：运行时层不该耦合「6 个仓库」的组装器；测试可以给一个假 lambda 跑真路径。
     */
    private val assembler: suspend (List<ChatMessagePart>) -> AssembledPrompt,
    private val chatStreamRepo: ChatStreamRepository,
    private val toolDispatcher: ToolDispatcher,
    private val compactor: ToolLoopCompactor?,
    private val parts: MutableList<ChatMessagePart>,
    private val stats: GenerationStatsCollector,
    private val onDelta: (List<ChatMessagePart>) -> Unit,
    private val onFirstToken: () -> Unit,
    private val onRoundAwaiting: () -> Unit,
    private val persist: suspend (
        List<ChatMessagePart>, String?, TokenUsage?, TokenUsage?, GenerationStats?, Long, Long,
    ) -> Unit,
    private val startedAt: Long,
    /** P7 Phase B：流式事件上报口（内核转发到 Flow<KernelEvent>）；默认零成本。 */
    private val streamListener: com.mine.minechat.core.agent.AgentLoopListener =
        com.mine.minechat.core.agent.AgentLoopListener.None,
) : AgentPorts<List<ChatMessagePart>> {

    /** 组装产物：采样快照 + 扁平消息表（运行时只用这两个）。 */
    data class AssembledPrompt(
        val sampling: SamplingParams?,
        val messages: List<PromptMessage>,
    )

    /** P8 订阅：逐请求解析产物——模型 + 服务商 + 会话配置 + 工具表 + 窗口预算（一并派生，不冻结）。 */
    data class ResolvedTurn(
        val model: ModelInfo,
        val provider: Provider,
        val sessionConfig: SessionConfig?,
        val toolDefinitions: List<ToolDefinition>,
    ) {
        val windowTokens: Int = TaskModelResolver.chatWindowTokens(model)
        /** 工具定义字符量（轮间预算分量，随工具表走）。 */
        val toolDefsChars: Int
            get() = toolDefinitions.sumOf { it.name.length + it.description.length + it.inputSchema.toString().length }
    }

    private var overflowRetried = false
    /** 末轮真实 usage（`persist` 的 lastUsage 列与轮间预算共用）；由中断收尾读取。 */
    var lastRoundUsage: TokenUsage? = null
        private set
    private var sampling: SamplingParams? = null
    private var streamStarted = false
    private var sawRoundContent = false
    private var lastResultChars = 0

    override suspend fun assemble(step: Int, input: List<ChatMessagePart>): List<PromptMessage> {
        val assembled = assembler(input)
        sampling = assembled.sampling // 只组装一次：采样参数在此快照，供后续每步请求复用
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
                // 溢出恢复（方案 D6）：上下文超限且本轮零内容 → 清旧+压缩一次、原请求重试一次（每次生成只恢复一次）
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
                // P8-4 瞬态梯度重试：429/5xx/网络瞬断按指数退避再来（最多 3 次）；
                // 已发出任何内容（思考/文本）一律不重试——半截内容与重试重复守卫。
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
        val cur = resolveTurn() // P8 订阅：每步现取——中途改模型/配置/工具这一步就生效
        val toolCalls = mutableListOf<ToolCall>()
        val nativeBlocks = mutableListOf<NativeBlock>()
        val roundTexts = mutableListOf<String>()
        var blockOrder: List<BlockKind> = emptyList()
        var usage: TokenUsage? = null
        chatStreamRepo.stream(
            ChatStreamRequest(
                messages = messages,
                modelId = cur.model.wireId,
                provider = cur.provider,
                tools = cur.toolDefinitions,
                maxTokens = sampling?.maxTokens,
                temperature = sampling?.temperature?.toFloat()
                    ?: resolveSampling(cur.sessionConfig, assistant).temperature,
                topP = sampling?.topP?.toFloat() ?: resolveSampling(cur.sessionConfig, assistant).topP,
                extraBody = (cur.model.thinking ?: cur.provider.type.defaultThinking()).buildExtraBody(),
            ),
        ).collect { event ->
            when (event) {
                is ChatStreamEvent.ThinkingDelta -> {
                    markStreamStarted()
                    sawRoundContent = true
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
                    // 真机回归修（2026-11-03）：工具占位帧必须进投影——此前只发事件不发快照，
                    // UI 停在「未闭合思考块」上计时不停、工具行不出现，直到下一轮首 delta 才整帧补上。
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
                // P8-4：带状态码抛出（LlmRetryPolicy 据此分类重试；文案保持原口径）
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
            // 原样回传（Claude 工具回环要求块序与签名不得改写）
            assistant = PromptMessage(
                role = "assistant",
                texts = roundTexts.joinToString("").takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList(),
                toolCalls = toolCalls,
                nativeBlocks = nativeBlocks,
                blockOrder = blockOrder,
            ),
            rewritten = rewritten,
        )
    }

    override suspend fun executeTools(step: Int, calls: List<ToolCall>): AgentToolsResult {
        // 整块到达网关（无 ToolCallStart 占位流，如 Gemini 风格）：轮首补 running 占位——
        // 工具行从执行一开始就可见（此前要等首个结果回来才出现，执行期 UI 无活动指示）。
        // 流式占位已存在的网关跳过（名字可能还是分片局部名，乱补会造永久高亮孤儿行——匹配序见 runToolRound 契约）。
        if (calls.isNotEmpty() && parts.none { it is ChatMessagePart.Tool && it.running }) {
            closeOpenThinking(parts)
            calls.forEach { call -> parts.add(ChatMessagePart.Tool(call.name, running = true)) }
            streamListener.onPartsSnapshot(parts.toList())
        }
        val output = runToolRound(
            toolDispatcher = toolDispatcher,
            toolCalls = calls,
            parts = parts,
            stats = stats,
            round = step,
            // 每个工具回填都同时走消费方回调（子代理契约）与内核快照（UI 投影）——
            // 此前只走回调且 UI 路径回调为 no-op，工具执行全程 UI 冻结。
            onDelta = { p -> onDelta(p); streamListener.onPartsSnapshot(p) },
        )
        lastResultChars = output.resultChars
        // 轮间等待指示：工具跑完即亮转圈（覆盖压缩与下一轮首字前的空窗，下一轮首 delta 熄灭）
        onRoundAwaiting()
        streamListener.onRoundAwaiting() // #64 P6：同上——内核事实口与消费方回调并存
        return AgentToolsResult(output.messages, output.resultChars, output.outcomes)
    }

    override suspend fun beforeNextStep(step: Int, messages: List<PromptMessage>): List<PromptMessage> {
        // 轮间预算（方案 D5）：工具结果回填后、下一轮请求前——两段式（清旧 → 仍越线则压缩）语义收口在 compactor 内
        val engine = compactor ?: return messages
        val cur = resolveTurn() // P8 订阅：预算窗口随当前模型走（模型换了窗口分母跟着换）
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
        val cur = resolveTurn() // 终局上报用的是实际收尾时的模型
        persist(final, cur.model.id, stats.usage(), lastRoundUsage, stats.stats(), startedAt, System.currentTimeMillis())
    }

    /**
     * 分段收尾（立即插话）：把本段已产出的半截**作为一条完整回答落库**。
     *
     * 与 [finish] 的差别只有一处：本段为空时**不报错**——用户刚发出就插话，模型可能一个字都没吐，
     * 此时段 1 无内容可落（`persist` 侧空响应本就跳过），不该因此把整个流程判失败。
     */
    override suspend fun finishSegment(result: AgentRunResult) {
        val final = finalParts(parts.toList())
        if (final.isEmpty()) return
        val cur = resolveTurn()
        persist(final, cur.model.id, stats.usage(), lastRoundUsage, stats.stats(), startedAt, System.currentTimeMillis())
    }

    private fun markStreamStarted() {
        if (streamStarted) return
        streamStarted = true
        stats.onFirstToken(System.currentTimeMillis())
        onFirstToken()
        streamListener.onFirstToken() // #64 P6：轮相位是内核事实——单一真相住内核在飞态
    }
}