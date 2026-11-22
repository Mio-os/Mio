package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.domain.tool.ToolDeclarations
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.domain.prompt.memory.StorySceneMemory
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.agent.AgentLoop
import com.mine.minechat.core.agent.AgentSessionInfo
import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.PendingKind
import com.mine.minechat.core.agent.runtime.ChatAgentPorts
import com.mine.minechat.core.agent.runtime.ResolvedTurn
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.agent.runtime.finalParts
import com.mine.minechat.core.agent.runtime.markInterruptedTools
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.tool.ToolRevealRegistry
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.GenerationStatsCollector
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.session.SessionRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// 聊天生成适配层（T9.3 自 feature:chat 随迁 core:agent/orchestrate）：解析模型/工具 → 建 ChatAgentPorts →
// 交给 AgentLoop 跑回合（循环本体在 core:agent）。依赖全为 core 接口 + 注入口，纯 JVM 零 UI。
// 契约：流正常收尾且归一非空才落库；中断也落库（persistPartial）；轮数不设界（maxSteps = Int.MAX_VALUE）。
class ChatGenerationRunner(
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val chatStreamRepo: ChatStreamRepository,
    private val toolCatalog: ToolCatalog,
    private val toolDispatcher: ToolDispatcher,
    private val toolDescriptionRepo: ToolDescriptionRepository,
    // enabled server id 读口（MCP 准入 = server.enabled）。
    private val mcpServerRepo: McpServerRepository,
    // 会话激活集（search_tools 命中件 → 下一轮声明进 tools）。
    private val revealRegistry: ToolRevealRegistry,
    private val promptAssembler: ChatPromptAssembler,
    // 工具循环的轮间瘦身（清旧/压缩/溢出恢复）。
    private val compactor: ToolLoopCompactor,
    // 会话事件日志（默认空实现）：埋点绝不抛、绝不影响生成。
    private val recorder: SessionRecorder = SessionRecorder.Noop,
    // 会话级 inbox：插话队列由内核持有，跨 run 存活（默认独立一份，测试/旧装配用）。
    private val inboxFor: (String) -> com.mine.minechat.core.agent.AgentInbox<List<ChatMessagePart>> =
        { com.mine.minechat.core.agent.AgentInbox() },
    // 四闸：pre-step / request 在循环里执行；默认空 = 全放行。
    private val hooks: com.mine.minechat.core.domain.tool.AgentHookBus =
        com.mine.minechat.core.domain.tool.AgentHookBus.EMPTY,
    private val roundAutomation: com.mine.minechat.core.domain.automation.RoundAutomation? = null,
    stepStore: InterventionStepStore? = null,
) {
    private val declarations = ToolDeclarations(toolCatalog, toolDispatcher, toolDescriptionRepo, mcpServerRepo, revealRegistry)

    private val interventionActions = InterventionActions(modelRepo, providerRepo, chatStreamRepo, toolCatalog,
        toolDispatcher, mcpServerRepo, revealRegistry, recorder)

    private val stepRunner = InterventionStepRunner(modelRepo, providerRepo, chatStreamRepo, declarations,
        toolDispatcher, revealRegistry, promptAssembler, recorder, stepStore)

    suspend fun intervention(
        identity: TurnIdentity, assistant: Assistant, config: SessionConfig, input: List<ChatMessagePart>,
        history: suspend () -> List<ChatMessage>,
    ): MainRunIntervention? {
        val plan = kotlin.coroutines.coroutineContext[MainInterventionPlan] ?: return null
        val scope = identity.copy(workspaceConfig = config,
            workspace = identity.workspace ?: promptAssembler.openWorkspace(identity.sessionId, config, temporary = false))
        val branch = if (plan.stages.any { stage -> stage.steps.any { it.enabled && it.context in setOf(
                com.mine.minechat.core.model.StepContext.RECENT, com.mine.minechat.core.model.StepContext.BRANCH,
                com.mine.minechat.core.model.StepContext.MESSAGES) } }) history() else emptyList()
        val beforeUser = branch.indexOfFirst { it.id == identity.userMessageId }.let { if (it < 0) branch else branch.take(it) }
        return MainRunIntervention(plan.stages, input, beforeUser, { phase, step, past, parts ->
            stepRunner.run(requireNotNull(plan.runId ?: identity.replyId), phase, step, scope, assistant, config, past, parts)
        }) { binding, args ->
            interventionActions.execute(plan.runId, binding, args, scope, config)
        }
    }

    suspend fun generate(
        // 本轮生成身份（会话/终稿锚/唤醒源/根会话）：由执行体从 TurnRequest 构造显式传入——身份即数据，不读全局选中
        identity: com.mine.minechat.core.domain.tool.TurnIdentity,
        assistant: Assistant,
        // 会话配置快照（生成零引用，路线/载荷/开关全读这份；null = 新聊天/坏 JSON 哨兵）
        sessionConfig: SessionConfig?,
        history: List<ChatMessage>,
        userInput: List<ChatMessagePart>,
        // 收到首个内容 delta 时回调（每轮首个 delta 各一次；按次传入以支持跨会话并发）
        onFirstToken: () -> Unit,
        // 工具轮结果回填完（即将发下一轮请求）时回调一次：亮「轮间等待」转圈。
        onRoundAwaiting: () -> Unit,
        persist: suspend (parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, startedAt: Long, finishedAt: Long) -> Unit,
        onDelta: (parts: List<ChatMessagePart>) -> Unit,
        // 回合/步边界上报：由内核 RunProgress 经执行体传入；默认零成本。
        listener: com.mine.minechat.core.agent.AgentLoopListener = com.mine.minechat.core.agent.AgentLoopListener.None,
        scope: GenerationScope? = null, // 无头生成覆盖（子代理）；null = 主聊天当前选中 + 助手当前值
        sessionModelId: String? = null, // 显式指定本轮聊天模型
        // 每步现读整个会话行的取值口——中途改模型/注入模式/工具下一步立刻生效；null = 冻结模式（测试/headless）
        sessionRefresher: (suspend () -> com.mine.minechat.core.model.ChatSession?)? = null,
        // 每步现读助手行的取值口——改角色卡/背景/备用开场白下一个请求即生效；null = 本 RUN 冻结（子代理/测试）。
        // 助手被中途删除时实现方返回 null，回落冻结快照（本 RUN 用旧卡跑完，不炸）。
        assistantRefresher: (suspend () -> Assistant?)? = null,
        onStepInputs: (suspend (TurnIdentity, List<PendingInput>) -> TurnIdentity?)? = null,
        // 按轮系统提示覆盖（流程分支路由指令通道，2026-11-12 随节点 SIMPLE 槽退役改用途）：非空时作为首条 system 消息注入；空 = 无覆盖
        systemPromptOverride: String = "",
        // 流程内协作不消费父队列；子任务可以禁工具并限制内部请求步数。
        isolatedInbox: Boolean = false,
        toolsEnabled: Boolean = true,
        maxSteps: Int = Int.MAX_VALUE,
        recordingSessionId: String? = null,
        receiptMessages: List<com.mine.minechat.core.model.PromptMessage> = emptyList(),
        allowSteer: Boolean = true,
        flowFinalIntervention: MainRunIntervention? = null,
        flowInterventionMaterials: List<ChatMessagePart> = emptyList(),
    ) {
        // FLOW 会话不经此路径执行的兜底守卫：绕过分派层带 FLOW 进来时可读回绝，绝不静默跑自由模式
        if ((sessionConfig ?: SessionConfig()).runMode == com.mine.minechat.core.model.RunMode.FLOW) {
            error("流程模式会话不经此路径执行（分派层漏接）；请走内核提交或切回自由模式。")
        }
        val initial = AgentConfigResolver.sessionSnapshot(sessionConfig, assistant)
        val originalInput = userInput.ifEmpty { history.lastOrNull { it.id == identity.userMessageId && it.role == com.mine.minechat.core.model.ChatRole.User }?.parts.orEmpty() }
        val active = if (isolatedInbox) null else intervention(identity, assistant, initial, originalInput) { history }
        val direct = active?.begin()
        if (direct != null) {
            val now = System.currentTimeMillis()
            listener.onTurnStart(1)
            val value = active.finish(direct)
            withContext(com.mine.minechat.core.domain.automation.CompletedReplySource(identity.runSource, identity.context)) {
                persist(value, null, null, null, null, now, System.currentTimeMillis())
            }
            listener.onPartsSnapshot(value)
            listener.afterTerminal { status ->
                if (status == com.mine.minechat.core.agent.AgentStatus.COMPLETED) {
                    listener.onCompleted(com.mine.minechat.core.agent.AgentRunResult(status, 0))
                }
            }
            return
        }
        val modelId = scope?.modelId ?: sessionModelId?.takeIf(String::isNotBlank) ?: initial.chatModelId
        if (modelId.isBlank()) error("尚未选择模型，请先在输入栏或「模型」页选一个模型。")
        val model = modelRepo.getById(modelId) ?: error("未找到模型「$modelId」，可能已被删除。")
        // 身份链按 id 直取（FK 同源），重名提供商互不干扰
        val provider = providerRepo.getById(model.providerId) ?: error("未找到服务商「${model.providerName}」，可能已被删除。")
        // 每步现取整包（模型+服务商+会话配置+工具表）——中途改 session 行任何字段下一步立刻生效；
        // 模型/服务商解析失败沿用上一份；配置/工具刷新失败沿用提交时冻结值。
        var lastGoodModel = model
        var lastGoodProvider = provider
        val sid = identity.sessionId
        val workspace = promptAssembler.openWorkspace(sid, initial, temporary = identity.runtimeConfig != null)
        val runIdentity = identity.copy(workspace = workspace, workspaceConfig = initial,
            acceptsRequiredReceipts = onStepInputs != null && !isolatedInbox)
        val segment = com.mine.minechat.core.agent.runtime.GenerationIdentity(runIdentity)
        val trace = generationTrace(kotlin.coroutines.coroutineContext, recorder, listener, sid) { segment.current }
        val excluded = if (identity.runSource == RunSource.SCHEDULE) setOf(SCHEDULE_TOOL_ID) else emptySet()
        val resolveTurn: suspend () -> ResolvedTurn = {
            val session = sessionRefresher?.invoke()
            val config = session?.let { AgentConfigResolver.forSession(it, assistant) } ?: initial
            val mid = scope?.modelId ?: config.chatModelId.ifBlank { modelId }
            if (mid != lastGoodModel.id || sessionRefresher != null) {
                modelRepo.getById(mid)?.let { m ->
                    providerRepo.getById(m.providerId)?.let { p -> lastGoodModel = m; lastGoodProvider = p }
                }
            }
            val tools = declarations.resolve(segment.current, scope?.localTools ?: config.localTools,
                lastGoodModel, lastGoodProvider, toolsEnabled, excluded, config)
            ResolvedTurn(lastGoodModel, lastGoodProvider, config, tools)
        }
        var pre = if (isolatedInbox) null else roundAutomation?.before(
            identity, assistant, AgentConfigResolver.sessionSnapshot(sessionConfig, assistant), model.id, history, userInput,
        )
        val parts = mutableListOf<ChatMessagePart>()
        val startedAt = System.currentTimeMillis()
        val stats = GenerationStatsCollector()
        var committingIntervention = false
        val ports = ChatAgentPorts(
            scope = scope,
            assistant = assistant,
            identity = runIdentity,
            currentIdentity = { segment.current },
            allowSteer = allowSteer,
            resolveTurn = resolveTurn,
            // 运行时接收组装后的消息和工作区注入。
            // 每个 REQ 都现读助手行（角色卡/开场白）+ 会话行（配置/模型）后整包重拼——
            // 配置类工具的「已生效」就是这条链兑现的。
            assembler = { input ->
                val cur = resolveTurn()
                val liveAssistant = assistantRefresher?.invoke() ?: assistant
                val assembled = promptAssembler.assemble(
                    liveAssistant, cur.sessionConfig, cur.model.wireId, history, input, sid,
                    thinkingPassback = cur.provider.thinkingPassback,
                    systemPromptOverride = systemPromptOverride,
                    // {{hasTool::*}} 门禁取值源 = 本步真实工具表（常驻 ∪ search_tools 已揭示）：
                    // 与下方 streamOnce 送进请求体的 cur.toolDefinitions 同一份，故提示词里声明的工具
                    // 恒等于模型真能调到的（ZCode session_guidance 的查证式声明）。揭示后下一步自动开闸。
                    toolNames = cur.toolDefinitions.mapTo(HashSet()) { it.name },
                    workspace = workspace,
                    deferWorkspace = true,
                )
                val prompt = assembled.messages.injectAutomationData(
                    pre, com.mine.minechat.core.model.Modality.IMAGE in cur.model.inputModalities,
                )
                ChatAgentPorts.AssembledPrompt(
                    if (receiptMessages.isEmpty()) prompt else prompt + receiptMessages, assembled.workspacePrompt, cur,
                )
            },
            chatStreamRepo = chatStreamRepo,
            toolDispatcher = toolDispatcher,
            compactor = compactor,
            parts = parts,
            stats = stats,
            onDelta = onDelta,
            onFirstToken = onFirstToken,
            onRoundAwaiting = onRoundAwaiting,
            persist = { result, usedModel, usage, lastUsage, stats, started, finished ->
                val media = if (kotlin.coroutines.coroutineContext[com.mine.minechat.core.domain.automation.CompletedReplySource.Key] != null)
                    pre?.attachments.orEmpty() else emptyList()
                val candidate = result + media.filterNot { it in result }
                val finalStage = active ?: flowFinalIntervention
                val completed = kotlin.coroutines.coroutineContext[com.mine.minechat.core.domain.automation.CompletedReplySource.Key] != null
                val final = if (completed && finalStage != null) {
                    committingIntervention = true
                    finalStage.finish(candidate)
                } else candidate
                persist(final, usedModel, usage, lastUsage, stats, started, finished)
                if (final != candidate) listener.onPartsSnapshot(final)
                committingIntervention = false
            },
            startedAt = startedAt,
            streamListener = listener, // 流式事件转发给内核
            landInputs = onStepInputs?.let { claim ->
                { inputs ->
                    val next = claim(segment.current, inputs)
                    if (next == null) false else {
                        if (inputs.any { it.kind == PendingKind.STEER }) pre = null
                        segment.move(next)
                        true
                    }
                }
            },
        )
        val loop = AgentLoop(
            ports = ports,
            info = AgentSessionInfo(recordingSessionId ?: sid, assistant.id.orEmpty(), model.wireId),
            recorder = recorder.scoped(sid, trace::context),
            // 插话队列 = 内核持有的会话级队列（跨 run 存活，撤回有权威状态）
            inbox = if (isolatedInbox) com.mine.minechat.core.agent.AgentInbox() else inboxFor(sid),
            // 轮数不设界（方案 D1）；库层默认 64 只约束其他消费者
            maxSteps = maxSteps,
            // 真实 turn/step 上报给内核（覆盖外层调度壳的单步粗报）
            listener = listener,
            // pre-step / request 四闸
            hooks = hooks,
        )
        // 生成中插话的输入侧已直连内核会话 inbox（2026-11-13 单队列改造）：不再经在飞循环的
        // attach/detach 登记面（AgentFeedHub 退役）——循环只消费（步边界领取/收口判定），入队归 UI/内核路由。
        // 中断收尾（取消 / 失败共用）：NonCancellable——点停止的瞬间连接报错也不能打断落库。
        // 执行中的工具行先写中断标记（模型下一轮可见「被停止」而非空结果），再走常规收尾归一。
        suspend fun persistPartial(): Boolean = withContext(NonCancellable) {
            val final = StorySceneMemory.forPersistence(finalParts(markInterruptedTools(parts.toList())), completed = false)
            if (final.isEmpty()) return@withContext false
            persist(final, model.id, stats.usage(), ports.lastRoundUsage, stats.stats().copy(interrupted = true), ports.segmentStartedAt, System.currentTimeMillis())
            true
        }
        try {
            withContext(trace + com.mine.minechat.core.domain.session.RequestSnapshot(recorder::snapshot)) { loop.run(userInput + (active?.materials ?: flowInterventionMaterials).forInterventionModel(model)) }
        } catch (e: CancellationException) {
            if (!committingIntervention) persistPartial()
            throw e
        } catch (e: Throwable) {
            throw if (!committingIntervention && persistPartial()) InterruptedWithPersistedPartial(e) else e
        } finally {
            identity.toolScopeId?.let(revealRegistry::clear)
        }
    }
}

// 中断但半截已落库（取消/失败路径 persistPartial 成功后换装上抛——消费方文案「已保留已生成的内容」）。
class InterruptedWithPersistedPartial(val original: Throwable) : Exception(original.message, original)
