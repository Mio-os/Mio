package com.mine.minechat.core.runtime

import com.mine.minechat.core.agent.AgentInbox
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.agent.orchestrate.ChatGenerationRunner
import com.mine.minechat.core.agent.orchestrate.ReplyCommitter
import com.mine.minechat.core.agent.orchestrate.SendTurnPipeline
import com.mine.minechat.core.agent.orchestrate.SubagentTurnRunner
import com.mine.minechat.core.agent.orchestrate.TurnPipelines
import com.mine.minechat.core.agent.orchestrate.generationErrorText
import com.mine.minechat.core.domain.automation.AutomationEventPort
import com.mine.minechat.core.domain.automation.RoundAutomation
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.FlowExecutionRepository
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.ContextBudget
import com.mine.minechat.core.domain.session.SessionTaskResolver
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SubagentSettlement
import com.mine.minechat.core.flow.execution.FlowTaskLive
import com.mine.minechat.core.flow.execution.FlowTurnService
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.GoalContinuation
import com.mine.minechat.core.kernel.KernelStore
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.RunContext
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.session.SessionRecorder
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
    private val automation: Lazy<RoundAutomation>,
    private val automationEvents: AutomationEventPort,
    private val timeline: RuntimeTimeline,
    private val greetings: com.mine.minechat.core.domain.greeting.GreetingSeeder,
) {
    fun create(
        scope: CoroutineScope,
        store: KernelStore,
        runner: ((String) -> AgentInbox<List<ChatMessagePart>>) -> ChatGenerationRunner,
        subagent: () -> SubagentTurnRunner,
        deleteSession: suspend (AgentKernel, String) -> Unit,
    ): AgentRuntime {
        val kernel = AgentKernel(scope, store).apply { sessionRecorder = recorder }
        val generation by lazy { runner { id -> AgentInbox(sharedQueue = kernel.inboxFor(id)) } }
        val goal = GoalContinuation(kernel)
        goal.submitFn = { sid, parts, source, context ->
            kernel.submit(TurnRequest.Send(sid, parts, source, context = context))
            true
        }

        fun completed(sid: String, reply: String, source: RunSource?, context: RunContext) {
            if (source == RunSource.USER && context.userInitiated && context.automationTaskId == null)
                automationEvents.turnCommitted(sid, reply)
            runCatching {
                automation.value.after(sid, reply, source, context) { timeline.changed(sid) }
            }.onFailure { MineLog.w("AgentRuntime", "Failed to submit reply automation", it) }
        }

        val committer = ReplyCommitter(messages) { sid, replyId, parts, info ->
            timeline.committed(sid, replyId, parts)
            if (info != null) {
                completed(sid, replyId, info.source, info.context)
                if (info.context.automationTaskId == null) {
                    scope.launch { settleManualSubagent(kernel, sid, replyId, parts, info.context) }
                }
            }
        }
        val send = SendTurnPipeline(
            sessionRepo = sessions, resolver = resolver, modelRepo = models, messageRepo = messages,
            budget = budget, presenter = committer, runner = { generation },
            nextId = ::nextId, reload = { timeline.changed(it) }, errorText = ::generationErrorText,
            onGoalCheck = goal::check, automationTasks = automationTasks, automationPresets = presets,
        )
        val flow = FlowTurnService(
            { generation }, sessions, models, messages, flowRepo,
            executions = flowExecutions, flowLive = flowLive, onCompletedReply = ::completed,
            onTimelineChanged = { timeline.changed(it) }, recorder = recorder,
        )
        kernel.executor = TurnPipelines(
            sendPipeline = send, flowPort = flow, headless = subagent, runner = { generation },
            presenter = committer, sessionRepo = sessions, resolver = resolver, messageRepo = messages,
            reload = { timeline.changed(it) }, errorText = ::generationErrorText, onFailure = { _, _ -> },
            prepareUser = com.mine.minechat.core.agent.orchestrate.UserTurnPreparation(messages, sessions, budget, greetings, timeline::changed),
            onPreparedSendFinished = goal::check,
        )
        kernel.createSessionFn = { id ->
            assistants.getById(id)?.let { assistant ->
                sessions.createSession(ChatSession(
                    id = nextId(), title = assistant.name.take(24), assistantId = id,
                    modelId = assistant.modelId, config = SessionConfig.of(assistant),
                )) { it }.id
            }
        }
        kernel.deleteSessionFn = { deleteSession(kernel, it) }
        kernel.listAssistantsFn = assistants::assistantsNow
        kernel.listSessionsFn = { assistant ->
            val ids = assistant?.let(::listOf) ?: assistants.assistantsNow().mapNotNull { it.id }
            ids.flatMap { sessions.observeByAssistant(it).first() }
        }
        kernel.getTimelineFn = { messages.getTimeline(it).messages }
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
