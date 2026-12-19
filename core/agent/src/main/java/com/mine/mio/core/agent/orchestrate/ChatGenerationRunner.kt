package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.agent.AgentLoop
import com.mine.mio.core.agent.AgentSessionInfo
import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.PendingKind
import com.mine.mio.core.agent.runtime.ChatAgentPorts
import com.mine.mio.core.agent.runtime.GenerationScope
import com.mine.mio.core.agent.runtime.OverflowRecoveryHook
import com.mine.mio.core.agent.runtime.ResolvedTurn
import com.mine.mio.core.agent.runtime.StepCompactionPolicy
import com.mine.mio.core.agent.runtime.ToolLoopCompactionPolicy
import com.mine.mio.core.agent.runtime.finalParts
import com.mine.mio.core.agent.runtime.markInterruptedTools
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.SessionContextDiff
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.TurnBeforeOutcome
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.lifecycle.TurnStoppingInput
import com.mine.mio.core.domain.lifecycle.TurnStoppingResult
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.prompt.memory.StorySceneMemory
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolDeclarations
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.Modality
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.session.SessionRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// 聊天生成适配层：解析模型/工具 → 运行可插拔 TurnLifecyclePipeline → 交给 AgentLoop 跑回合。
// 不再硬编码具体干预或回合自动化实现，一切插入件经 TurnPipelineRegistry 动态接入。
class ChatGenerationRunner(
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val chatStreamRepo: ChatStreamRepository,
    private val toolCatalog: ToolCatalog,
    private val toolDispatcher: ToolDispatcher,
    private val toolDescriptionRepo: ToolDescriptionRepository,
    private val mcpServerRepo: McpServerRepository,
    private val revealRegistry: ToolRevealRegistry,
    private val promptAssembler: ChatPromptAssembler,
    private val compactor: ToolLoopCompactor,
    private val recorder: SessionRecorder = SessionRecorder.Noop,
    private val inboxFor: (String) -> com.mine.mio.core.agent.AgentInbox<List<ChatMessagePart>> =
        { com.mine.mio.core.agent.AgentInbox() },
    private val hooks: AgentHookBus = AgentHookBus.EMPTY,
    pipelineRegistry: TurnPipelineRegistry? = null,
    private val compactionPolicyProvider: () -> StepCompactionPolicy? = { null },
    private val workspaceHookLoader: com.mine.mio.core.domain.workspace.WorkspaceHookLoader? = null,
    private val flowHub: FlowTelemetryHub = FlowTelemetryHub.shared,
) {
    private val declarations = ToolDeclarations(toolCatalog, toolDispatcher, toolDescriptionRepo, mcpServerRepo, revealRegistry)

    val pipelineRegistry: TurnPipelineRegistry = pipelineRegistry ?: TurnPipelineRegistry().apply {
        registerPersistencePartsFilter("builtin.story_scene_persistence", StorySceneMemory::forPersistence)
    }

    suspend fun generate(
        identity: TurnIdentity,
        assistant: Assistant,
        sessionConfig: SessionConfig?,
        history: List<ChatMessage>,
        userInput: List<ChatMessagePart>,
        onFirstToken: () -> Unit,
        onRoundAwaiting: () -> Unit,
        persist: suspend (parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, startedAt: Long, finishedAt: Long) -> Unit,
        onDelta: (parts: List<ChatMessagePart>) -> Unit,
        listener: com.mine.mio.core.agent.AgentLoopListener = com.mine.mio.core.agent.AgentLoopListener.None,
        scope: GenerationScope? = null,
        sessionModelId: String? = null,
        sessionRefresher: (suspend () -> com.mine.mio.core.model.ChatSession?)? = null,
        assistantRefresher: (suspend () -> Assistant?)? = null,
        onStepInputs: (suspend (TurnIdentity, List<PendingInput>) -> TurnIdentity?)? = null,
        systemPromptOverride: String = "",
        isolatedInbox: Boolean = false,
        toolsEnabled: Boolean = true,
        maxSteps: Int? = DEFAULT_MAIN_MAX_STEPS,
        recordingSessionId: String? = null,
        receiptMessages: List<com.mine.mio.core.model.PromptMessage> = emptyList(),
        sessionReminders: List<com.mine.mio.core.model.PromptMessage> = emptyList(),
        resumed: Boolean = false,
        allowSteer: Boolean = true,
        isMainSession: Boolean = true,
        onCheckpoint: (suspend (parts: List<ChatMessagePart>, appendFromIndex: Int, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, startedAt: Long) -> Unit)? = null,
    ) {
        val initial = AgentConfigResolver.sessionSnapshot(sessionConfig)
        val originalInput = userInput.ifEmpty {
            history.lastOrNull { it.id == identity.userMessageId && it.role == com.mine.mio.core.model.ChatRole.User }?.parts.orEmpty()
        }
        val modelId = scope?.modelId ?: sessionModelId?.takeIf(String::isNotBlank) ?: initial.chatModelId
        val runId = listener.executionId ?: identity.replyId
        val hookAudit = recorder.hookAuditSink(identity.sessionId, listener)
        val enabledHooks = initial.enabledHooks
        val sid = identity.sessionId
        val workspace = promptAssembler.openWorkspace(sid, initial, temporary = identity.runtimeConfig != null)
        try {
        val workspaceHookMount = if (!isolatedInbox && runId != null && workspace != null && workspaceHookLoader != null) {
            workspaceHookLoader.mountForRun(runId, sid, workspace, pipelineRegistry).also { mount ->
                if (mount.notice != null) {
                    hookAudit(
                        com.mine.mio.core.domain.lifecycle.HookExecutionRecord(
                            hookId = "workspace.hooks.trust_gate",
                            event = "workspace.hooks",
                            outcome = com.mine.mio.core.domain.lifecycle.HookOutcome.SKIPPED,
                            durationMs = 0L,
                            detail = mount.notice,
                            sessionId = sid,
                            runId = runId,
                        ),
                    )
                }
            }
        } else null
        val parts = mutableListOf<ChatMessagePart>()
        val hookTracker = TurnHookPartTracker(
            parts = parts,
            listener = listener,
            onDelta = onDelta,
            auditSink = hookAudit,
        )
        val turnPipeline = if (isolatedInbox) null else pipelineRegistry.turnPipeline(
            sessionId = identity.sessionId,
            assistantId = assistant.id,
            runId = runId,
            onRecord = hookTracker::onRecord,
            enabledHooks = enabledHooks,
        )
        val turnContext = if (turnPipeline == null) null else TurnLifecycleContext(
            runId = runId,
            sessionId = identity.sessionId,
            replyId = identity.replyId,
            identity = identity,
            assistant = assistant,
            config = initial,
            input = originalInput,
            modelId = modelId,
            isMainSession = isMainSession,
            history = { history },
            reportActivity = hookTracker::onActivity,
        )
        var before = if (turnPipeline != null && turnContext != null) {
            turnPipeline.runBeforeTurn(turnContext)
        } else TurnBeforeOutcome()

        val shortCircuit = before.shortCircuitReply
        if (shortCircuit != null && turnPipeline != null && turnContext != null) {
            val now = System.currentTimeMillis()
            listener.onTurnStart(1)
            val combined = parts.toList() + shortCircuit
            hookTracker.beginAfterTurn()
            val after = turnPipeline.runAfterTurn(turnContext, combined, before.materials, before.attachments)
            val afterHooks = hookTracker.drainAfterTurnParts()
            val value = if (afterHooks.isEmpty()) after else after + afterHooks.filterNot { it in after }
            withContext(com.mine.mio.core.domain.automation.CompletedReplySource(identity.runSource, identity.context)) {
                persist(value, null, null, null, null, now, System.currentTimeMillis())
            }
            listener.onPartsSnapshot(value)
            listener.afterTerminal { status ->
                if (status == com.mine.mio.core.agent.AgentStatus.COMPLETED) {
                    val text = value.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
                    if (text.isNotBlank()) listener.onOutputReady(text = text)
                    listener.onCompleted(com.mine.mio.core.agent.AgentRunResult(status, 0))
                }
            }
            return
        }

        if (modelId.isBlank()) error("尚未选择模型，请先在输入栏或「模型」页选一个模型。")
        val model = modelRepo.getById(modelId) ?: error("未找到模型「$modelId」，可能已被删除。")
        val provider = providerRepo.getById(model.providerId) ?: error("未找到服务商「${model.providerName}」，可能已被删除。")
        var lastGoodModel = model
        var lastGoodProvider = provider
        val runIdentity = identity.copy(
            workspace = workspace,
            workspaceConfig = initial,
            acceptsRequiredReceipts = onStepInputs != null && !isolatedInbox,
            assistantId = assistant.id,
            runId = runId,
        )
        val initialReminders = buildList {
            workspaceHookMount?.notice?.let { notice ->
                add(com.mine.mio.core.model.PromptMessage(role = "system", texts = listOf("<system-reminder>\n$notice\n</system-reminder>")))
            }
            if (!isolatedInbox) {
                val startup = pipelineRegistry.consumePendingSessionContexts(sid)
                SessionContextDiff().project(startup, SessionLifecycleSource.STARTUP)?.let(::add)
                if (resumed) {
                    val resumeContexts = pipelineRegistry.sessionPipeline(sid, assistant.id, enabledHooks, hookAudit).run(
                        SessionLifecycleInput(sid, assistant.id.orEmpty(), SessionLifecycleSource.RESUME),
                    )
                    SessionContextDiff().project(resumeContexts, SessionLifecycleSource.RESUME)?.let(::add)
                }
            }
            addAll(sessionReminders)
        }
        val segment = com.mine.mio.core.agent.runtime.GenerationIdentity(runIdentity)
        val trace = generationTrace(kotlin.coroutines.coroutineContext, recorder, listener, sid) { segment.current }
        val excluded = if (!identity.context.capabilities(identity.runSource).allowScheduleTools) setOf(SCHEDULE_TOOL_ID) else emptySet()
        val resolveTurn: suspend () -> ResolvedTurn = {
            val session = sessionRefresher?.invoke()
            val config = session?.let { AgentConfigResolver.forSession(it) } ?: initial
            val mid = scope?.modelId ?: config.chatModelId.ifBlank { modelId }
            if (mid != lastGoodModel.id || sessionRefresher != null) {
                modelRepo.getById(mid)?.let { m ->
                    providerRepo.getById(m.providerId)?.let { p -> lastGoodModel = m; lastGoodProvider = p }
                }
            }
            val resolved = declarations.resolveWithOffers(
                segment.current, scope?.localTools ?: config.localTools,
                lastGoodModel, lastGoodProvider, toolsEnabled, excluded, config,
            )
            ResolvedTurn(lastGoodModel, lastGoodProvider, config, resolved.definitions, resolved.comfyOffers)
        }
        val startedAt = System.currentTimeMillis()
        val stats = GenerationStatsCollector()
        var committingAfterTurn = false
        val runOverflowHook = OverflowRecoveryHook(compactor, assistant, resolveTurn)
        val overflowRunRegistration = if (runId != null && !isolatedInbox) {
            pipelineRegistry.registerStepHook(
                id = OverflowRecoveryHook.HOOK_ID,
                hook = runOverflowHook,
                priority = OverflowRecoveryHook.DEFAULT_PRIORITY,
                scope = HookScope.Run(runId),
            )
        } else null
        val runStepHooks = AgentHookBus.composite(
            hooks,
            pipelineRegistry.stepHookBusFor(sessionId = sid, assistantId = assistant.id, runId = runId, enabledHooks = enabledHooks),
            if (overflowRunRegistration == null) AgentHookBus(listOf(runOverflowHook)) else AgentHookBus.EMPTY,
            if (turnPipeline != null && turnContext != null) {
                AgentHookBus(listOf(turnPipeline.asStopAgentHook(turnContext)))
            } else AgentHookBus.EMPTY,
        )
        val compactDiff = SessionContextDiff()
        val ports = ChatAgentPorts(
            assistant = assistant,
            identity = runIdentity,
            currentIdentity = { segment.current },
            allowSteer = allowSteer,
            hooks = runStepHooks,
            onCompacted = {
                val contexts = pipelineRegistry.sessionPipeline(sid, assistant.id, enabledHooks, hookAudit).run(
                    SessionLifecycleInput(sid, assistant.id.orEmpty(), SessionLifecycleSource.COMPACT),
                )
                compactDiff.project(contexts, SessionLifecycleSource.COMPACT)
            },
            prefixRevisionProvider = {
                val session = sessionRefresher?.invoke()
                val config = session?.let { AgentConfigResolver.forSession(it) } ?: initial
                val mid = scope?.modelId ?: config.chatModelId.ifBlank { modelId }
                val liveModel = if (mid != lastGoodModel.id || sessionRefresher != null) {
                    modelRepo.getById(mid) ?: lastGoodModel
                } else lastGoodModel
                promptAssembler.prefixRevision(
                    assistant = assistantRefresher?.invoke() ?: assistant,
                    sessionConfig = config,
                    modelWireId = liveModel.wireId,
                    systemPromptOverride = systemPromptOverride,
                    sessionId = sid,
                    runId = runId,
                )
            },
            resolveModelById = { mid ->
                modelRepo.getById(mid)?.let { m -> providerRepo.getById(m.providerId)?.let { p -> m to p } }
            },
            includeDefaultRecoveryHooks = !pipelineRegistry.hasStepHook(com.mine.mio.core.agent.runtime.DefaultLlmRetryHook.HOOK_ID),
            includeOverflowRecoveryHook = false,
            onSegmentReset = {
                runOverflowHook.reset()
                hookTracker.reset()
            },
            preparePartsForPersistence = { raw, completed ->
                pipelineRegistry.preparePartsForPersistence(raw, completed, sid, assistant.id, runId, enabledHooks)
            },
            resolveTurn = resolveTurn,
            assembler = { input ->
                val cur = resolveTurn()
                val liveAssistant = assistantRefresher?.invoke() ?: assistant
                val effectiveHistory = if (userInput.isEmpty()) history.overrideTailUserText(identity.userMessageId, before.overrideInputText) else history
                val assembled = promptAssembler.assemble(
                    liveAssistant, cur.sessionConfig, cur.model.wireId, effectiveHistory, input, sid,
                    thinkingPassback = cur.provider.thinkingPassback,
                    systemPromptOverride = systemPromptOverride,
                    toolNames = cur.toolDefinitions.mapTo(HashSet()) { it.name },
                    workspace = workspace,
                    deferWorkspace = true,
                    runId = runId,
                    parentSessionId = runIdentity.rootSessionId,
                )
                val prompt = assembled.messages.injectBeforeTurnPromptAdditions(
                    before.promptAdditions, before.modelImages, Modality.IMAGE in cur.model.inputModalities,
                )
                val withReminders = if (initialReminders.isEmpty()) prompt else prompt + initialReminders
                ChatAgentPorts.AssembledPrompt(
                    if (receiptMessages.isEmpty()) withReminders else withReminders + receiptMessages, assembled.workspacePrompt, cur,
                )
            },
            chatStreamRepo = chatStreamRepo,
            toolDispatcher = toolDispatcher,
            compactor = compactor,
            compactionPolicy = compactionPolicyProvider() ?: ToolLoopCompactionPolicy(compactor),
            flowHub = flowHub,
            parts = parts,
            stats = stats,
            onDelta = onDelta,
            onFirstToken = onFirstToken,
            onRoundAwaiting = onRoundAwaiting,
            persist = { result, usedModel, usage, lastUsage, stats, started, finished ->
                val completed = kotlin.coroutines.coroutineContext[com.mine.mio.core.domain.automation.CompletedReplySource.Key] != null
                val final = when {
                    completed && turnPipeline != null && turnContext != null -> {
                        committingAfterTurn = true
                        hookTracker.beginAfterTurn()
                        val after = turnPipeline.runAfterTurn(turnContext, result, before.materials, before.attachments)
                        val afterHooks = hookTracker.drainAfterTurnParts()
                        if (afterHooks.isEmpty()) after else after + afterHooks.filterNot { it in after }
                    }
                    else -> result
                }
                persist(final, usedModel, usage, lastUsage, stats, started, finished)
                if (final != result) listener.onPartsSnapshot(final)
                committingAfterTurn = false
            },
            startedAt = startedAt,
            onCheckpoint = onCheckpoint,
            streamListener = listener,
            landInputs = onStepInputs?.let { claim ->
                { inputs ->
                    val next = claim(segment.current, inputs)
                    if (next == null) false else {
                        if (inputs.any { it.kind == PendingKind.STEER }) {
                            before = before.copy(attachments = emptyList(), promptAdditions = emptyList(), modelImages = emptyList())
                        }
                        segment.move(next)
                        true
                    }
                }
            },
        )
        val loop = AgentLoop(
            ports = ports,
            info = AgentSessionInfo(recordingSessionId ?: sid, assistant.id.orEmpty(), model.wireId, runId = runId),
            recorder = recorder.scoped(sid, trace::context),
            inbox = if (isolatedInbox) com.mine.mio.core.agent.AgentInbox() else inboxFor(sid),
            maxSteps = maxSteps,
            listener = listener,
            hooks = runStepHooks,
        )
        suspend fun persistPartial(): Boolean = withContext(NonCancellable) {
            val final = pipelineRegistry.preparePartsForPersistence(
                finalParts(markInterruptedTools(parts.toList())),
                completed = false,
                sessionId = sid,
                assistantId = assistant.id,
                runId = runId,
                enabledHooks = enabledHooks,
            )
            if (final.none { it !is ChatMessagePart.Hook && it !is ChatMessagePart.NativeState }) return@withContext false
            persist(
                final, model.id, stats.usage(), ports.lastRoundUsage,
                ports.persistenceStats().copy(interrupted = true), ports.segmentStartedAt, System.currentTimeMillis(),
            )
            true
        }
        val injectedMaterials = before.materials.adaptMaterialsForModel(model)
        suspend fun notifyTurnError(err: Throwable, aborted: Boolean) {
            if (turnPipeline != null && turnContext != null) withContext(NonCancellable) {
                turnPipeline.runTurnError(com.mine.mio.core.domain.lifecycle.TurnErrorContext(turnContext, err, aborted))
            }
        }
        try {
            withContext(trace + com.mine.mio.core.domain.session.RequestSnapshot(recorder::snapshot)) {
                loop.run(userInput.overrideInputText(before.overrideInputText) + injectedMaterials)
            }
        } catch (e: CancellationException) {
            if (!committingAfterTurn) persistPartial()
            notifyTurnError(e, aborted = true)
            throw e
        } catch (e: Throwable) {
            notifyTurnError(e, aborted = false)
            throw if (!committingAfterTurn && persistPartial()) InterruptedWithPersistedPartial(e) else e
        } finally {
            identity.toolScopeId?.let(revealRegistry::clear)
        }
        } finally {
            if (runId != null && !isolatedInbox) pipelineRegistry.clearScope(HookScope.Run(runId))
        }
    }

    companion object {
        val DEFAULT_MAIN_MAX_STEPS: Int? = AgentLoop.DEFAULT_MAX_STEPS
        val DEFAULT_SUBAGENT_MAX_STEPS: Int? = null
    }
}

// 中断但半截已落库（取消/失败路径 persistPartial 成功后换装上抛——消费方文案「已保留已生成的内容」）。
class InterruptedWithPersistedPartial(val original: Throwable) : Exception(original.message, original)
