package com.mine.mio.core.runtime

import com.mine.mio.core.agent.AgentInbox
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.orchestrate.ChatGenerationRunner
import com.mine.mio.core.agent.orchestrate.ReplyCommitter
import com.mine.mio.core.agent.orchestrate.SendTurnPipeline
import com.mine.mio.core.agent.orchestrate.SubagentTurnRunner
import com.mine.mio.core.agent.orchestrate.TurnModeRegistry
import com.mine.mio.core.agent.orchestrate.TurnPipelines
import com.mine.mio.core.agent.orchestrate.generationErrorText
import com.mine.mio.core.agent.orchestrate.hookAuditSink
import com.mine.mio.core.domain.automation.AutomationEventPort
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.FlowExecutionRepository
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.session.SessionTaskResolver
import com.mine.mio.core.domain.session.SessionTurnResult
import com.mine.mio.core.domain.session.SubagentSettlement
import com.mine.mio.core.flow.execution.FlowTaskLive
import com.mine.mio.core.flow.execution.FlowTurnService
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.KernelHostConfig
import com.mine.mio.core.kernel.KernelStore
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.session.SessionRecorder
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class AgentRuntimeFactory(
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val messages: MessageRepository,
    private val models: ModelRepository,
    private val flowRepo: FlowRepository,
    private val flowExecutions: FlowExecutionRepository,
    private val flowLive: FlowTaskLive,
    private val resolver: SessionTaskResolver,
    private val budget: ContextBudget,
    private val recorder: SessionRecorder,
    private val automationTasks: AutomationRepository,
    private val presets: PresetRepository,
    private val automationEvents: AutomationEventPort,
    private val timeline: RuntimeTimeline,
    private val greetings: com.mine.mio.core.domain.greeting.GreetingSeeder,
    private val pipelineRegistry: TurnPipelineRegistry? = null,
    private val modeRegistry: TurnModeRegistry? = null,
    private val harnessContext: com.mine.mio.core.domain.harness.HarnessContext? = null,
) {
    fun create(
        scope: CoroutineScope,
        store: KernelStore,
        runner: ((String) -> AgentInbox<List<ChatMessagePart>>) -> ChatGenerationRunner,
        subagent: () -> SubagentTurnRunner,
        deleteSession: suspend (AgentKernel, String) -> Unit,
    ): AgentRuntime {
        val kernel = AgentKernel(scope, store)
        val generation by lazy { runner { id -> AgentInbox(sharedQueue = kernel.inboxFor(id)) } }
        val committedRegistry = harnessContext?.pipelineRegistry ?: pipelineRegistry ?: TurnPipelineRegistry()
        val automationCommittedHook = object : TurnLifecycleHook {
            override val id: String = "builtin.automation_committed"
            override val priority: Int = 90

            override fun onTurnCommitted(context: TurnCommittedContext) {
                if (context.context.capabilities(context.source).allowRoundAutomation) {
                    automationEvents.turnCommitted(context.sessionId, context.replyId)
                }
            }
        }
        if (harnessContext != null) {
            harnessContext.registerTurnHook(automationCommittedHook)
        } else {
            committedRegistry.registerTurnHook(automationCommittedHook)
        }
        harnessContext?.provide(
            com.mine.mio.core.domain.harness.HarnessServiceKeys.GOAL_HOST,
            object : com.mine.mio.core.domain.harness.GoalContinuationHost {
                override fun isSendHeld(sessionId: String): Boolean = kernel.isSendHeld(sessionId)
                override fun goalFor(sessionId: String) = kernel.goalFor(sessionId)
                override fun submitGoalTurn(sessionId: String, parts: List<ChatMessagePart>, context: RunContext): Boolean {
                    kernel.submit(TurnRequest.Send(sessionId, parts, RunSource.GOAL, context = context))
                    return true
                }
            },
        )

        fun completed(sid: String, reply: String, parts: List<ChatMessagePart>, source: RunSource?, context: RunContext) {
            committedRegistry
                .turnPipeline(sessionId = sid, onRecord = recorder.hookAuditSink(sid))
                .notifyCommitted(TurnCommittedContext(sid, reply, parts, source, context), backgroundScope = scope)
        }

        val committer = ReplyCommitter(messages) { sid, replyId, parts, info ->
            timeline.committed(sid, replyId, parts)
            if (info != null) {
                completed(sid, replyId, parts, info.source, info.context)
                if (info.context.automationTaskId == null) {
                    scope.launch { settleManualSubagent(kernel, sid, replyId, parts, info.context) }
                }
            }
        }
        val send = SendTurnPipeline(
            sessionRepo = sessions, resolver = resolver, modelRepo = models, messageRepo = messages,
            budget = budget, presenter = committer, runner = { generation },
            nextId = ::nextId, reload = { timeline.changed(it) }, errorText = ::generationErrorText,
            automationTasks = automationTasks, automationPresets = presets,
        )
        val flow = FlowTurnService(
            { generation }, sessions, models, messages, flowRepo,
            executions = flowExecutions, flowLive = flowLive,
            onCompletedReply = { sid, reply, parts, source, ctx -> completed(sid, reply, parts, source, ctx) },
            onTimelineChanged = { timeline.changed(it) }, recorder = recorder,
            pipelineRegistry = committedRegistry,
        )
        kernel.attachHost(
            config = KernelHostConfig(
                createSession = { id ->
                    assistants.getById(id)?.let { assistant ->
                        val createdId = sessions.createSession(ChatSession(
                            id = nextId(), title = assistant.name.take(24), assistantId = id,
                            modelId = assistant.modelId, config = SessionConfig.of(assistant),
                        )) { it }.id
                        val startupContexts = committedRegistry.sessionPipeline(
                            sessionId = createdId,
                            assistantId = id,
                            onRecord = recorder.hookAuditSink(createdId),
                            enabledHooks = assistant.enabledHooks,
                        ).run(
                            SessionLifecycleInput(createdId, id, SessionLifecycleSource.STARTUP),
                        )
                        committedRegistry.stashPendingSessionContexts(createdId, startupContexts)
                        createdId
                    }
                },
                // 删会话统一经 deleteSession → SessionLifecycle.notifyDeleted 先跑完 DELETE 钩子（含记忆游标与缓存清理），再自动回收 HookScope.Session。
                deleteSession = { sid -> deleteSession(kernel, sid) },
                listAssistants = assistants::assistantsNow,
                listSessions = { assistant ->
                    val ids = assistant?.let(::listOf) ?: assistants.assistantsNow().mapNotNull { it.id }
                    ids.flatMap { sessions.observeByAssistant(it).first() }
                },
                getTimeline = { messages.getTimeline(it).messages },
            ),
            executor = TurnPipelines(
                sendPipeline = send, flowPort = flow, headless = subagent, runner = { generation },
                presenter = committer, sessionRepo = sessions, resolver = resolver, messageRepo = messages,
                reload = { timeline.changed(it) }, errorText = ::generationErrorText, onFailure = { _, _ -> },
                prepareUser = com.mine.mio.core.agent.orchestrate.UserTurnPreparation(messages, sessions, budget, greetings, timeline::changed),
                modeRegistry = modeRegistry,
                harnessEvents = harnessContext?.events,
            ),
            sessionRecorder = recorder,
        )
        kernel.onSessionSettled = { sid, lastRunId, state ->
            val session = sessions.getById(sid)
            val assistantId = session?.assistantId?.takeIf { it.isNotBlank() }
            val enabledHooks = session?.config?.enabledHooks.orEmpty()
            committedRegistry
                .turnPipeline(
                    sessionId = sid,
                    assistantId = assistantId,
                    runId = lastRunId.value,
                    onRecord = recorder.hookAuditSink(sid),
                    enabledHooks = enabledHooks,
                )
                .runTurnSettled(
                    com.mine.mio.core.domain.lifecycle.TurnSettledContext(
                        sessionId = sid,
                        lastRunId = lastRunId.value,
                        terminalState = state.name.lowercase(),
                        assistantId = assistantId,
                    ),
                )
        }
        return AgentRuntime(kernel)
    }

    private suspend fun settleManualSubagent(
        kernel: AgentKernel, sessionId: String, replyId: String,
        parts: List<ChatMessagePart>, context: RunContext,
    ) {
        val session = sessions.getById(sessionId) ?: return
        if (session.sessionType != SessionType.SUBAGENT || session.dispatchedByAutomation) return
        val parent = session.parentSessionId ?: return
        val result = SessionTurnResult(replyId, parts, null, SessionTurnResult.Status.COMPLETED)
        kernel.postSubagentReceipt(SubagentSettlement.event(sessionId, parent, result)
            .copy(context = context.continuation()), replyId)
    }

    private fun nextId() = UUID.randomUUID().toString()
}
