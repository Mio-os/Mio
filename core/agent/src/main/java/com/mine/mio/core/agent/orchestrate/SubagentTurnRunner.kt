package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.agent.AgentInbox
import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentRunResult
import com.mine.mio.core.agent.AgentStatus
import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.inboxRowId
import com.mine.mio.core.domain.automation.CompletedReplySource
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import kotlin.coroutines.coroutineContext
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.session.SessionResolution
import com.mine.mio.core.domain.session.SessionTaskResolver
import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.domain.session.SessionTurnResult
import com.mine.mio.core.domain.session.SubagentSettlement
import com.mine.mio.core.domain.task.ContextCompressor
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowPorts
import com.mine.mio.core.session.SessionRecorder
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// 子代理运行期生命周期观测口：供 core:runtime 挂载持久化状态快照与无进展停滞监控。
interface SubagentLifecycleObserver {
    fun onStarted(agentId: String, parentSessionId: String, title: String) {}
    fun onProgress(agentId: String, activeTool: String? = null) {}
    fun onTerminal(agentId: String, status: SessionTurnResult.Status) {}
}

// 子代理回合管线（服务化方案 T9.3 SubagentPipeline，自 feature:chat HeadlessTurnRunner 管线本体随迁）：
// 子代理执行策略配置：支持经 HarnessContext.services 热覆写默认步数上限与嵌套代理策略。
data class SubagentExecutionConfig(
    val defaultMaxSteps: Int? = ChatGenerationRunner.DEFAULT_SUBAGENT_MAX_STEPS,
    val maxStepsCeiling: Int? = ChatGenerationRunner.DEFAULT_MAIN_MAX_STEPS,
    val allowNestedAgent: Boolean = false,
) {
    companion object {
        val SERVICE_KEY: com.mine.mio.core.domain.harness.ServiceKey<SubagentExecutionConfig> =
            com.mine.mio.core.domain.harness.ServiceKey("agent.subagent_config")
    }
}

// resolve→generate→persist 与结算，纯 JVM 零 UI；内核客户端（start/cancel 走 kernel）留 feature 侧薄壳。
class SubagentTurnRunner(
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val chatStreamRepo: ChatStreamRepository,
    private val toolCatalog: Lazy<ToolCatalog>,
    private val toolDispatcher: Lazy<ToolDispatcher>,
    private val toolDescriptionRepo: ToolDescriptionRepository,
    private val mcpServerRepo: McpServerRepository,
    private val revealRegistry: ToolRevealRegistry,
    private val promptAssembler: ChatPromptAssembler,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    // 会话任务解析口（T9.1）：会话 + 助手统一解析；失败文案在此映射（与旧逐仓直查逐字一致）。
    private val resolver: SessionTaskResolver,
    settingsRepo: UserProfileRepository,
    private val postReceipt: (AgentEvent, String) -> Unit = { _, _ -> },
    // 会话事件日志：子代理回合同样留痕，与主聊天共用同一份记录器。
    private val recorder: SessionRecorder = SessionRecorder.Noop,
    // 共享内核队列：支持运行中 agent_send 轮内插话纠偏。
    private val inboxFor: (String) -> AgentInbox<List<ChatMessagePart>> = { AgentInbox() },
    // 生命周期观测器（状态快照落盘与无进展停滞监控）。
    private val lifecycleObserver: SubagentLifecycleObserver? = null,
    private val hooks: com.mine.mio.core.domain.tool.AgentHookBus = com.mine.mio.core.domain.tool.AgentHookBus.EMPTY,
    private val pipelineRegistry: com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry? = null,
    private val compactionPolicyProvider: () -> com.mine.mio.core.agent.runtime.StepCompactionPolicy? = { null },
    private val executionConfigProvider: () -> SubagentExecutionConfig? = { null },
    private val flowHub: FlowTelemetryHub = FlowTelemetryHub.shared,
) {

    // 首次真正派发才建 runner（ToolCatalog 在单例装配完成前不可取，破构造环）。
    private val runner: ChatGenerationRunner by lazy {
        ChatGenerationRunner(
            modelRepo = modelRepo,
            providerRepo = providerRepo,
            chatStreamRepo = chatStreamRepo,
            toolCatalog = toolCatalog.value,
            toolDispatcher = toolDispatcher.value,
            toolDescriptionRepo = toolDescriptionRepo,
            mcpServerRepo = mcpServerRepo,
            revealRegistry = revealRegistry,
            promptAssembler = promptAssembler,
            compactor = ToolLoopCompactor(
                engine = ContextCompressor(modelRepo, providerRepo, chatStreamRepo),
                settingsRepo = settingsRepo,
            ),
            recorder = recorder,
            inboxFor = inboxFor,
            hooks = hooks,
            pipelineRegistry = pipelineRegistry,
            compactionPolicyProvider = compactionPolicyProvider,
            flowHub = flowHub,
        )
    }

    // Subagent 执行体（执行体分派层直调）：跑一轮 + 终局 messageId 报内核 + 回调收尾。
    suspend fun execute(spec: SessionTurnRequest, replyId: String, listener: AgentLoopListener) {
        val parentId = spec.requiredParentSessionId ?: sessionRepo.getById(spec.sessionId)?.parentSessionId
        val subPort = "subagent.${spec.sessionId}"
        val dispatchFlow = parentId?.takeIf { it.isNotBlank() }?.let { pid ->
            flowHub.begin(
                from = FlowModules.TOOLS,
                to = FlowModules.SUBAGENT,
                label = "委派子代理",
                sessionId = pid,
                runId = replyId,
                fromPort = FlowPorts.TOOLS_EXEC,
                toPort = subPort,
                subTarget = subPort,
            )
        }
        val result = try {
            flowHub.withFlow(
                from = FlowModules.SUBAGENT,
                to = FlowModules.INBOX,
                label = "执行子代理回合",
                sessionId = spec.sessionId,
                parentSessionId = parentId,
                runId = replyId,
                fromPort = subPort,
                toPort = FlowPorts.INBOX_INGRESS,
                subTarget = subPort,
            ) { handle ->
                val res = runTurn(spec, replyId, listener)
                val phase = when (res.status) {
                    SessionTurnResult.Status.COMPLETED -> FlowPhase.OK
                    SessionTurnResult.Status.ABORTED -> FlowPhase.CANCELLED
                    SessionTurnResult.Status.FAILED -> FlowPhase.ERROR
                }
                handle.finish(phase = phase, label = "子代理回合结束 (${res.status.name.lowercase()})")
                dispatchFlow?.finish(phase = phase, label = "子代理完成 (${res.status.name.lowercase()})")
                if (!parentId.isNullOrBlank()) {
                    flowHub.emitInstant(
                        from = FlowModules.SUBAGENT,
                        to = FlowModules.TOOLS,
                        label = "子代理回执",
                        phase = phase,
                        sessionId = parentId,
                        runId = replyId,
                        fromPort = subPort,
                        toPort = FlowPorts.TOOLS_SUBAGENT_RESULT,
                        subTarget = subPort,
                    )
                }
                res
            }
        } finally {
            dispatchFlow?.close()
        }
        when (result.status) {
            SessionTurnResult.Status.COMPLETED -> Unit
            SessionTurnResult.Status.ABORTED -> listener.onTurnAborted()
            SessionTurnResult.Status.FAILED -> listener.onTurnFailed(result.error ?: "子会话运行失败")
        }
        listener.afterTerminal { status ->
            val settled = if (result.status != SessionTurnResult.Status.COMPLETED) result else when (status) {
                AgentStatus.COMPLETED -> result
                AgentStatus.ABORTED -> SessionTurnResult(null, emptyList(), null, SessionTurnResult.Status.ABORTED)
                AgentStatus.FAILED -> failed("保存子代理运行结果失败")
            }
            withContext(NonCancellable) {
                try {
                    lifecycleObserver?.onTerminal(spec.sessionId, settled.status)
                    if (spec.requiredParentSessionId == null && spec.source != RunSource.SCHEDULE) {
                        settle(spec.sessionId, listener.executionId ?: replyId, settled, spec.parentContinuation)
                    }
                } finally {
                    spec.onFinished(settled)
                }
            }
        }
    }

    // 自动化派发由规则执行器按回传配置结算。
    private suspend fun settle(sessionId: String, executionId: String, result: SessionTurnResult, context: com.mine.mio.core.model.RunContext) {
        val session = sessionRepo.getById(sessionId) ?: return
        if (session.dispatchedByAutomation) return
        val parent = session.parentSessionId ?: return
        postReceipt(SubagentSettlement.event(sessionId, parent, result).copy(context = context.continuation()), executionId)
    }

    private suspend fun runTurn(request: SessionTurnRequest, replyId: String, listener: AgentLoopListener): SessionTurnResult {
        // 会话 + 助手经解析口一次拿全（T9.1）；失败文案逐字保持旧直查口径
        val resolution = resolver.resolve(request.sessionId)
        if (resolution is SessionResolution.Failed) {
            return failed("子代理会话已不存在（${request.sessionId}）。")
        }
        val resolved = resolution as SessionResolution.Resolved
        val session = resolved.session
        val assistant = resolved.effectiveAssistant
        val config = AgentConfigResolver.forDelegation(request.context.overrideConfig ?: resolved.config, request.modelId)
        val modelId = config.chatModelId
        if (modelId.isBlank()) return failed("未绑定聊天模型。")
        modelRepo.getById(modelId) ?: return failed("模型已不存在（id=$modelId）。")
        val hookAudit = recorder.hookAuditSink(session.id, listener)
        val subagentPipeline = pipelineRegistry?.subagentPipeline(
            sessionId = session.id,
            assistantId = assistant.id,
            onRecord = hookAudit,
            enabledHooks = config.enabledHooks,
        )
        val startOutcome = subagentPipeline?.runStart(
            com.mine.mio.core.domain.lifecycle.SubagentStartContext(
                sessionId = session.id,
                parentSessionId = session.parentSessionId,
                assistantId = assistant.id,
                title = session.title,
                modelId = modelId,
                source = request.source ?: RunSource.SUBAGENT,
                input = request.input,
                rolePromptOverride = request.rolePromptOverride,
                maxSteps = request.maxSteps,
                allowedToolNames = request.allowedToolNames,
            ),
        )
        startOutcome?.blockedReason?.let { reason ->
            return failed("子代理启动被钩子阻断：$reason")
        }
        val effectiveInput = startOutcome?.input ?: request.input
        val effectiveRolePrompt = startOutcome?.rolePromptOverride ?: request.rolePromptOverride
        val effectiveRequestedMaxSteps = startOutcome?.maxSteps ?: request.maxSteps
        val subagentStartedAt = System.nanoTime()
        val history = messageRepo.getTimeline(session.id).messages
        val startupReminders = if (history.isEmpty() && pipelineRegistry != null) {
            val contexts = pipelineRegistry.sessionPipeline(
                sessionId = session.id,
                assistantId = assistant.id,
                enabledHooks = config.enabledHooks,
                onRecord = hookAudit,
            ).run(
                com.mine.mio.core.domain.lifecycle.SessionLifecycleInput(
                    session.id,
                    assistant.id.orEmpty(),
                    com.mine.mio.core.domain.lifecycle.SessionLifecycleSource.STARTUP,
                ),
            )
            listOfNotNull(
                com.mine.mio.core.domain.lifecycle.SessionContextDiff()
                    .project(contexts, com.mine.mio.core.domain.lifecycle.SessionLifecycleSource.STARTUP),
            )
        } else emptyList()
        var currentUserId = UUID.randomUUID().toString()
        var currentReplyId = replyId
        messageRepo.appendUser(
            sessionId = session.id,
            id = currentUserId,
            parts = effectiveInput,
        )
        sessionRepo.touch(session.id)
        session.parentSessionId?.takeIf { it.isNotBlank() }?.let { parentId ->
            lifecycleObserver?.onStarted(session.id, parentId, session.title)
        }

        var persisted: Persisted? = null
        // 轮身份：会话 = 本会话，根 = 父会话（goal 域权限据此拒子代理建目标）；
        val identity = TurnIdentity(
            sessionId = session.id,
            replyId = currentReplyId,
            runSource = request.source ?: RunSource.SUBAGENT,
            rootSessionId = session.parentSessionId,
            context = request.context,
            allowedToolNames = request.allowedToolNames,
            maxPermissionMode = request.maxPermissionMode,
        )
        val observedListener = if (lifecycleObserver == null) listener else ObservingListener(
            delegate = listener,
            agentId = session.id,
            observer = lifecycleObserver,
        )
        suspend fun notifySubagentEnd(outcome: SessionTurnResult) {
            if (subagentPipeline == null || subagentPipeline.isEmpty()) return
            withContext(NonCancellable) {
                subagentPipeline.runEnd(
                    com.mine.mio.core.domain.lifecycle.SubagentEndContext(
                        sessionId = session.id,
                        parentSessionId = session.parentSessionId,
                        assistantId = assistant.id,
                        title = session.title,
                        status = outcome.status.name.lowercase(),
                        resultText = outcome.parts.filterIsInstance<ChatMessagePart.Text>()
                            .joinToString("\n") { it.content }
                            .take(4000),
                        error = outcome.error,
                        durationMs = (System.nanoTime() - subagentStartedAt) / 1_000_000L,
                    ),
                )
            }
        }
        try {
            val execConfig = executionConfigProvider() ?: SubagentExecutionConfig()
            val requestedSteps = effectiveRequestedMaxSteps ?: execConfig.defaultMaxSteps
            val effectiveMaxSteps = requestedSteps?.let { raw ->
                val minOne = raw.coerceAtLeast(1)
                execConfig.maxStepsCeiling?.coerceAtLeast(1)?.let { minOne.coerceAtMost(it) } ?: minOne
            }
            val effectiveLocalTools = if (execConfig.allowNestedAgent) {
                config.localTools
            } else {
                config.localTools.filter { it != AGENT_TOOL_ID }
            }
            runner.generate(
                identity = identity,
                assistant = assistant,
                sessionConfig = config,
                history = history,
                userInput = effectiveInput,
                onFirstToken = {
                    lifecycleObserver?.onProgress(session.id)
                    request.onFirstToken()
                },
                onRoundAwaiting = request.onRoundAwaiting,
                persist = { parts, usedModelId, usage, lastUsage, stats, startedAt, finishedAt ->
                    val segReplyId = currentReplyId
                    if (persisted?.id != segReplyId) {
                        val write = suspend {
                            messageRepo.appendAssistant(
                                sessionId = session.id,
                                id = segReplyId,
                                parts = parts,
                                modelId = usedModelId,
                                usage = usage,
                                lastUsage = lastUsage,
                                stats = stats,
                                createdAt = startedAt,
                                finishedAt = finishedAt,
                            )
                            sessionRepo.touch(session.id)
                        }
                        if (coroutineContext[CompletedReplySource] == null) write()
                        else listener.stageFinalReply(segReplyId, write)
                        persisted = Persisted(segReplyId, parts, usage)
                    }
                },
                onDelta = request.onDelta,
                onCheckpoint = { parts, appendFrom, usedModelId, usage, lastUsage, stats, startedAt ->
                    val segReplyId = currentReplyId
                    if (persisted?.id != segReplyId) {
                        messageRepo.persistAssistantCheckpoint(
                            sessionId = session.id,
                            id = segReplyId,
                            parts = parts,
                            modelId = usedModelId,
                            usage = usage,
                            lastUsage = lastUsage,
                            stats = stats,
                            createdAt = startedAt,
                            appendFromIndex = appendFrom,
                        )
                    }
                },
                listener = observedListener,
                isMainSession = false,
                sessionReminders = startupReminders,
                systemPromptOverride = effectiveRolePrompt.orEmpty(),
                maxSteps = effectiveMaxSteps,
                scope = com.mine.mio.core.agent.runtime.GenerationScope(
                    sessionId = session.id,
                    modelId = modelId,
                    localTools = effectiveLocalTools,
                ),
                onStepInputs = { currentIdentity, inputs ->
                    var lastUserId = currentUserId
                    for (input in inputs) {
                        val rowId = inboxRowId(input.id)
                        messageRepo.appendUser(
                            sessionId = session.id,
                            id = rowId,
                            parts = input.deliveryParts(),
                            source = input.source.name.lowercase(),
                        )
                        lastUserId = rowId
                    }
                    sessionRepo.touch(session.id)
                    lifecycleObserver?.onProgress(session.id)
                    currentUserId = lastUserId
                    currentReplyId = UUID.randomUUID().toString()
                    persisted = null
                    currentIdentity.copy(replyId = currentReplyId, userMessageId = currentUserId)
                },
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            return result(persisted, SessionTurnResult.Status.ABORTED).also { notifySubagentEnd(it) }
        } catch (e: Throwable) {
            return result(persisted, SessionTurnResult.Status.FAILED, e.message ?: e.javaClass.simpleName).also { notifySubagentEnd(it) }
        }
        return result(persisted, SessionTurnResult.Status.COMPLETED).also { notifySubagentEnd(it) }
    }

    private fun result(
        persisted: Persisted?,
        status: SessionTurnResult.Status,
        error: String? = null,
    ) = SessionTurnResult(
        messageId = persisted?.id,
        parts = persisted?.parts.orEmpty(),
        usage = persisted?.usage,
        status = status,
        error = error,
    )

    private fun failed(reason: String) = SessionTurnResult(
        messageId = null,
        parts = emptyList(),
        usage = null,
        status = SessionTurnResult.Status.FAILED,
        error = reason,
    )

    private data class Persisted(
        val id: String,
        val parts: List<ChatMessagePart>,
        val usage: TokenUsage?,
    )

    private class ObservingListener(
        private val delegate: AgentLoopListener,
        private val agentId: String,
        private val observer: SubagentLifecycleObserver,
    ) : AgentLoopListener by delegate {
        override fun onStepEnd(turn: Int, step: Int) {
            observer.onProgress(agentId, activeTool = null)
            delegate.onStepEnd(turn, step)
        }

        override fun onToolCallStart(name: String, arguments: String) {
            observer.onProgress(agentId, activeTool = name)
            delegate.onToolCallStart(name, arguments)
        }

        override fun onToolCallResult(name: String, isError: Boolean, result: String) {
            observer.onProgress(agentId, activeTool = null)
            delegate.onToolCallResult(name, isError, result)
        }

        override fun onSteerClaimed(messages: List<PendingInput>) {
            observer.onProgress(agentId, activeTool = null)
            delegate.onSteerClaimed(messages)
        }

        override fun onCompleted(result: AgentRunResult) {
            observer.onProgress(agentId, activeTool = null)
            delegate.onCompleted(result)
        }
    }
}
