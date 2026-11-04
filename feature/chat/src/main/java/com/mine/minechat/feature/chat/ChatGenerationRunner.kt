package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoop
import com.mine.minechat.core.agent.AgentSessionInfo
import com.mine.minechat.core.agent.runtime.ChatAgentPorts
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.agent.runtime.finalParts
import com.mine.minechat.core.agent.runtime.resolveLocalTools
import com.mine.minechat.core.agent.runtime.resolveModelId
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.ChatInputMapper
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.tool.ToolRevealRegistry
import com.mine.minechat.core.domain.tool.poolTools
import com.mine.minechat.core.domain.tool.residentToolsWithRevealed
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.GenerationStatsCollector
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.session.SessionRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 聊天生成**适配层**（M1）：解析模型/工具 → 建 [ChatAgentPorts] → 交给 [AgentLoop] 跑回合。
 *
 * 与 M0 的区别：循环本体已搬进 `core:agent`（回合/步/工具/收口/事件全在那边），
 * 这里只剩「准备上下文 + 中断收尾」两件事——**UI 回调签名一字未改**。
 *
 * 保留的三条旧契约：
 * - 落库门槛：流正常收尾且归一后非空才落库（空响应判错，不落「（空回复）」）；
 * - **中断也落库**：取消/失败统一 [persistPartial]（断网半截不丢），差别只在出声与否；
 * - 轮数不设界（方案 D1）：边界 = 上下文预算 + 溢出恢复 + 用户停止（故 `maxSteps` 传 `Int.MAX_VALUE`）。
 */
internal class ChatGenerationRunner(
    private val selection: ChatSelection,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val chatStreamRepo: ChatStreamRepository,
    private val toolCatalog: ToolCatalog,
    private val toolDispatcher: ToolDispatcher,
    private val toolDescriptionRepo: ToolDescriptionRepository,
    /** #67：enabled server id 读口（MCP 准入 = server.enabled，与池子解析同源）。 */
    private val mcpServerRepo: McpServerRepository,
    /** #67 激活制：会话激活集（search_tools 命中件 → 下一轮声明进 tools）。 */
    private val revealRegistry: ToolRevealRegistry,
    private val promptAssembler: ChatPromptAssembler,
    /** 工具循环的轮间瘦身（清旧/压缩/溢出恢复，`design/功能/工具循环预算/方案.md`）。 */
    private val compactor: ToolLoopCompactor,
    /** 会话事件日志（M0，默认空实现）：埋点绝不抛、绝不影响生成。 */
    private val recorder: SessionRecorder = SessionRecorder.Noop,
    /** 生成中插话的两层投递口（见 [AgentFeedHub]）。 */
    private val feed: AgentFeedHub = AgentFeedHub(),
    /**
     * 会话级 inbox（甲-1）：插话队列由内核持有，**跨 run 存活**。
     * 默认给一份独立的（测试/旧装配用）。
     */
    private val inboxFor: (String) -> com.mine.minechat.core.agent.AgentInbox<List<ChatMessagePart>> =
        { com.mine.minechat.core.agent.AgentInbox() },
    /** 四闸（P3）：pre-step / request 在循环里执行；默认空 = 全放行。 */
    private val hooks: com.mine.minechat.core.domain.tool.AgentHookBus =
        com.mine.minechat.core.domain.tool.AgentHookBus.EMPTY,
) {

    suspend fun generate(
        assistant: Assistant,
        /** 会话配置快照（#47：生成零引用，路线/载荷/开关全读这份；null = 新聊天/坏 JSON 哨兵）。 */
        sessionConfig: SessionConfig?,
        history: List<ChatMessage>,
        userInput: List<ChatMessagePart>,
        /** 收到首个内容 delta 时回调（每轮首个 delta 各回调一次——同时熄灭首响等待与轮间等待；按次传入以支持跨会话并发）。 */
        onFirstToken: () -> Unit,
        /** 工具轮结果回填完（即将发下一轮请求）时回调一次：亮「轮间等待」转圈，覆盖压缩与下一轮首字前的空窗。 */
        onRoundAwaiting: () -> Unit,
        persist: suspend (parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, startedAt: Long, finishedAt: Long) -> Unit,
        onDelta: (parts: List<ChatMessagePart>) -> Unit,
        /** 回合/步边界上报（T1.5）：由内核的 RunProgress 经 ChatTurnExecutor 传入；默认零成本。 */
        listener: com.mine.minechat.core.agent.AgentLoopListener = com.mine.minechat.core.agent.AgentLoopListener.None,
        scope: GenerationScope? = null, // 无头生成覆盖（子代理）；null = 主聊天当前选中 + 助手当前值
        sessionModelId: String? = null, // 本会话的模型（会话级权威，见 [resolveModelId]）
        /** P8 订阅：每步现读整个会话行的取值口——中途改模型/注入模式/采样/工具下一步立刻生效；null = 冻结模式（测试/headless）。 */
        sessionRefresher: (suspend () -> ChatSession?)? = null,
    ) {
        // #65 M2→P7 收官：FLOW 分派住 ChatTurnExecutor（内核装配的唯一执行体）——本守卫只剩兜底职责：
        // 绕过分派层的旧路（如直接调 generate 的误用）带着 FLOW 会话进来时**可读回绝**，绝不静默跑自由模式。
        // 例外：FlowTurnService 的节点协作就是流程路径本身（自带 runMode 中和后的 config，见其 KDoc）。
        if ((sessionConfig ?: SessionConfig()).runMode == com.mine.minechat.core.model.RunMode.FLOW) {
            error("流程模式会话不经此路径执行（分派层漏接）；请走内核提交或切回自由模式。")
        }
        val modelId = resolveModelId(scope, sessionModelId, assistant)
        if (modelId.isBlank()) error("尚未选择模型，请先在输入栏或「模型」页选一个模型。")
        val model = modelRepo.getById(modelId) ?: error("未找到模型「$modelId」，可能已被删除。")
        // 身份链按 id 直取（FK 同源），不再按名换算——重名提供商互不干扰
        val provider = providerRepo.getById(model.providerId) ?: error("未找到服务商「${model.providerName}」，可能已被删除。")
        // P8 全订阅解析器：每步现取整包（模型+服务商+会话配置+工具表）——中途改 session 行任何字段下一步立刻生效；
        // 模型/服务商解析失败沿用上一份（被删不炸轮）；配置/工具刷新失败沿用提交时冻结值。
        var lastGoodModel = model
        var lastGoodProvider = provider
        val resolveTurn: suspend () -> ChatAgentPorts.ResolvedTurn = {
            val session = sessionRefresher?.invoke()
            val config = session?.config ?: sessionConfig
            val mid = session?.modelId?.takeIf { it.isNotBlank() } ?: lastGoodModel.id
            if (mid != lastGoodModel.id || sessionRefresher != null) {
                modelRepo.getById(mid)?.let { m ->
                    providerRepo.getById(m.providerId)?.let { p -> lastGoodModel = m; lastGoodProvider = p }
                }
            }
            // #67 工具按需暴露（每步现取）：池子 = 本地 100% 入池 + enabled server 的 MCP 工具；
            // 常驻 = 助手/会话勾选的本地组（resolveLocalTools：scope > 会话快照 > 助手）∪ **会话激活集**
            // （search_tools 命中件——激活制：function calling 硬边界 = 可调用 ⇔ 在请求声明里，命中件
            // 下一轮起被正式声明才可带参调用）→ 套用用户覆盖描述。MCP 工具不常驻，靠搜索激活后调用。
            val overrides = toolDescriptionRepo.overrides.first()
            val serverIds = mcpServerRepo.servers.first().filter { it.enabled }.map { it.id }
            val revealSid = scope?.sessionId ?: selection.selectedSessionId.value
            val revealed = revealRegistry.revealed(revealSid.orEmpty())
            val tools = residentToolsWithRevealed(
                toolCatalog.poolTools(serverIds),
                resolveLocalTools(scope, config, assistant),
                revealed,
            ).map { tool ->
                val override = overrides[tool.definition.name]
                if (override == null) tool.definition else tool.definition.copy(description = override)
            }
            MineLog.w(
                "ToolReveal",
                "resolveTurn sid=${revealSid.orEmpty()} 激活=${revealed.size}件${revealed.take(8)} → 本次声明 tools=${tools.map { it.name }.take(12)}",
            )
            ChatAgentPorts.ResolvedTurn(lastGoodModel, lastGoodProvider, config, tools)
        }
        val parts = mutableListOf<ChatMessagePart>()
        val startedAt = System.currentTimeMillis()
        // sessionId 供记忆注入六宏的会话级池（{{memory_session}}/{{profile_session}})
        val sid = scope?.sessionId ?: selection.selectedSessionId.value
        val stats = GenerationStatsCollector()
        val ports = ChatAgentPorts(
            scope = scope,
            assistant = assistant,
            resolveTurn = resolveTurn,
            // ST 组装留在这里（消费者侧）：运行时只收「采样快照 + 扁平消息表」
            assembler = { input ->
                val cur = resolveTurn()
                val assembled = promptAssembler.assemble(assistant, cur.sessionConfig, cur.model.wireId, history, input, sid)
                ChatAgentPorts.AssembledPrompt(assembled.sampling, assembled.messages)
            },
            chatStreamRepo = chatStreamRepo,
            toolDispatcher = toolDispatcher,
            compactor = compactor,
            parts = parts,
            stats = stats,
            onDelta = onDelta,
            onFirstToken = onFirstToken,
            onRoundAwaiting = onRoundAwaiting,
            persist = persist,
            startedAt = startedAt,
            streamListener = listener, // P7 Phase B：流式事件转发给内核
        )
        val loop = AgentLoop(
            ports = ports,
            info = AgentSessionInfo(sid.orEmpty(), assistant.id.orEmpty(), model.wireId),
            recorder = recorder,
            // 插话队列 = 内核持有的会话级队列（跨 run 存活，撤回有权威状态）
            inbox = inboxFor(sid.orEmpty()),
            // 轮数不设界（方案 D1）；库层默认 64 只约束其他消费者
            maxSteps = Int.MAX_VALUE,
            // T1.5：真实 turn/step 上报给内核（外层调度壳的单步粗报会被这里的细粒度覆盖）
            listener = listener,
            // P3：pre-step / request 四闸
            hooks = hooks,
        )
        // 生成中插话：两层入口登记到当前循环（没有登记 = UI 回退到普通发送）
        val logSid = sid.orEmpty()
        // 插话 / 排队共用一条待送达队列：只入队，绝不注入当前回合（next-turn 语义）
        fun promptOf(parts: List<ChatMessagePart>): PromptMessage {
            val (text, images) = ChatInputMapper.userInputOf(parts)
            return PromptMessage("user", listOfNotNull(text.takeIf { it.isNotBlank() }), images = images)
        }
        feed.attach(
            sessionId = logSid,
            steer = { parts -> loop.steer(promptOf(parts), previewOf(parts)) },
            followUp = { parts -> loop.followUp(promptOf(parts), previewOf(parts)) },
            queued = loop.queued,
            removeQueued = { id -> loop.removeQueued(id) },
            steers_ = loop.steers,
            removeSteer = { id -> loop.removeSteer(id) },
        )
        // 中断收尾（取消 / 失败共用）：NonCancellable——点停止的瞬间连接报错也不能打断落库
        suspend fun persistPartial(): Boolean = withContext(NonCancellable) {
            val final = finalParts(parts.toList())
            if (final.isEmpty()) return@withContext false
            persist(final, model.id, stats.usage(), ports.lastRoundUsage, stats.stats(), startedAt, System.currentTimeMillis())
            true
        }
        try {
            loop.run(userInput)
        } catch (e: CancellationException) {
            persistPartial()
            throw e
        } catch (e: Throwable) {
            throw if (persistPartial()) InterruptedWithPersistedPartial(e) else e
        } finally {
            feed.detach(logSid)
        }
    }

    /** 排队条目的预览文本（输入区显示用；纯图/纯附件给占位词）。 */
    private fun previewOf(parts: List<ChatMessagePart>): String {
        val text = ChatInputMapper.userInputOf(parts).first.trim()
        return when {
            text.isNotEmpty() -> text.take(60)
            parts.any { it is ChatMessagePart.Image } -> "[图片]"
            else -> "[附件]"
        }
    }
}