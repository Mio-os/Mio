package com.mine.minechat.di

import android.content.Context
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.agent.orchestrate.ChatGenerationRunner
import com.mine.minechat.core.domain.automation.AutomationTurnPort
import com.mine.minechat.core.domain.greeting.GreetingSeeder
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.session.RuntimeTimelineUpdates
import com.mine.minechat.core.domain.session.SessionLifecycleCommands
import com.mine.minechat.core.domain.session.SessionSendCommands
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.domain.task.ContextCompressor
import com.mine.minechat.core.domain.tool.BackgroundResultSink
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.domain.workspace.WorkspaceRebinder
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.FileKernelStore
import com.mine.minechat.core.kernel.KernelStore
import com.mine.minechat.core.runtime.AgentRuntime
import com.mine.minechat.core.runtime.AgentRuntimeFactory
import com.mine.minechat.core.runtime.RuntimeAutomationTurns
import com.mine.minechat.core.runtime.RuntimeBackgroundDelivery
import com.mine.minechat.core.runtime.RuntimeSessionSend
import com.mine.minechat.core.runtime.RuntimeTimeline
import com.mine.minechat.core.runtime.SessionLifecycle
import com.mine.minechat.core.runtime.WorkspaceBindingService
import com.mine.minechat.core.session.JsonlSessionLog
import com.mine.minechat.core.session.JsonlSessionRecorder
import com.mine.minechat.core.session.PromptSnapshotStore
import com.mine.minechat.core.session.SessionRecorder
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

private class RuntimeScope {
    val value = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}

internal val agentRuntimeModule = module {
    single { RuntimeScope() }
    single<KernelStore> {
        FileKernelStore(File(androidContext().filesDir, "session-log"), get<RuntimeScope>().value, terminals = get())
    }
    single { RuntimeTimeline() }
    single<RuntimeTimelineUpdates> { get<RuntimeTimeline>() }
    single { GreetingSeeder(get(), get()) }
    single { com.mine.minechat.core.flow.execution.FlowTaskLive() }
    single<com.mine.minechat.core.domain.repository.FlowTaskProgress> { get<com.mine.minechat.core.flow.execution.FlowTaskLive>() }
    // 会话任务解析口（T9.1，服务化方案）：会话 + 助手统一解析；执行体/程序化轮/子代理共用。
    single<com.mine.minechat.core.domain.session.SessionTaskResolver> {
        com.mine.minechat.core.agent.orchestrate.SessionTaskResolverImpl(get(), get())
    }
    // 上下文压缩决策口（T9.2，服务化方案）：判定 + 执行在 core:agent/orchestrate；引擎 = ContextCompressor。
    single<com.mine.minechat.core.domain.session.ContextBudget> {
        val engine = com.mine.minechat.core.domain.task.ContextCompressor(get(), get(), get())
        com.mine.minechat.core.agent.orchestrate.ContextBudgetImpl(get(), get(), get(), get(), engine::compress)
    }
    // ST 组装管线接线面：各仓库 → PromptBuilder；Settings/Model 仓储供宏接线，Memory 仓储供记忆注入六宏，
    // Skill 仓储供 {{skill}} 技能目录宏（#72 M6 L1，只承载描述）。
    single {
        ChatPromptAssembler(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get())
    }
    // 会话事件日志：写口 filesDir/session-log 单写者顺序落盘，prompt 快照内容寻址；写失败静默不影响生成。
    single { com.mine.minechat.core.agent.orchestrate.InterventionStepStore(File(androidContext().filesDir, "session-log/interventions")) }
    single<SessionRecorder> {
        val context: Context = get()
        val root = File(context.filesDir, "session-log")
        JsonlSessionRecorder(
            sink = JsonlSessionLog(root, CoroutineScope(SupervisorJob() + Dispatchers.IO)),
            snapshots = PromptSnapshotStore(root),
        )
    }
    // GoalAccess：工具 goal_set/goal_complete 与收口续跑共用（T9.4：内核是 app 单例，goalFor 不依赖执行体接线）。
    single<com.mine.minechat.core.domain.tool.GoalAccess> {
        object : com.mine.minechat.core.domain.tool.GoalAccess {
            private fun access(sessionId: String) = get<com.mine.minechat.core.kernel.AgentKernel>().goalFor(sessionId)
            override fun get(sessionId: String) = access(sessionId).get(sessionId)
            override fun set(sessionId: String, goal: com.mine.minechat.core.model.Goal?) = access(sessionId).set(sessionId, goal)
            override fun compareAndSet(sessionId: String, expected: com.mine.minechat.core.model.Goal, updated: com.mine.minechat.core.model.Goal) =
                access(sessionId).compareAndSet(sessionId, expected, updated)
        }
    }
    // 子代理回合管线（#81 T9.3 SubagentPipeline，core:agent/orchestrate）：resolve→generate→persist 与结算；
    // ToolCatalog/Dispatcher 用 lazy 断开构造环。
    single {
        val koin = getKoin()
        com.mine.minechat.core.agent.orchestrate.SubagentTurnRunner(
            modelRepo = get(),
            providerRepo = get(),
            chatStreamRepo = get(),
            toolCatalog = lazy { koin.get() },
            toolDispatcher = lazy { koin.get() },
            toolDescriptionRepo = get(),
            mcpServerRepo = get(),
            revealRegistry = get(),
            promptAssembler = get(),
            messageRepo = get(),
            sessionRepo = get(),
            resolver = get(),
            settingsRepo = get(),
            postReceipt = get<com.mine.minechat.core.kernel.AgentKernel>()::postSubagentReceipt,
            recorder = get(),
        )
    }

    single {
        val koin = getKoin()
        AgentRuntimeFactory(
            sessions = get(), assistants = get(), messages = get(), models = get(),
            flowRepo = get(), flowExecutions = get(), flowLive = get(), resolver = get(), budget = get(),
            recorder = get(), automationTasks = get(), presets = get(), automation = lazy { koin.get() },
            automationEvents = get(), timeline = get(), greetings = get(),
        )
    }
    single {
        val koin = getKoin()
        val scope = get<RuntimeScope>().value
        get<AgentRuntimeFactory>().create(
            scope = scope,
            store = get(),
            runner = { inboxFor ->
                ChatGenerationRunner(
                    modelRepo = koin.get(), providerRepo = koin.get(), chatStreamRepo = koin.get(),
                    toolCatalog = koin.get(), toolDispatcher = koin.get(), toolDescriptionRepo = koin.get(),
                    mcpServerRepo = koin.get(), revealRegistry = koin.get(), promptAssembler = koin.get(),
                    compactor = ToolLoopCompactor(ContextCompressor(koin.get(), koin.get(), koin.get(), timeoutMs = 120_000), koin.get()),
                    stepStore = koin.get(),
                    recorder = koin.get(), inboxFor = inboxFor, hooks = koin.get(), roundAutomation = koin.get(),
                )
            },
            subagent = { koin.get() },
            deleteSession = { _, sid -> koin.get<SessionLifecycleCommands>().deleteSessions(listOf(sid)) },
        )
    }
    single<com.mine.minechat.core.domain.session.HistoryRuns> { com.mine.minechat.core.kernel.KernelHistoryRuns(get()) }
    single<AgentKernel> { get<AgentRuntime>().kernel }
    single<SessionSendCommands> { RuntimeSessionSend(get(), get(), get()) }
    single<com.mine.minechat.core.domain.session.AgentPresentation> {
        com.mine.minechat.core.runtime.RuntimePresentation(get(), get<com.mine.minechat.core.runtime.RuntimeInteractions>()::awaitingConfirmation)
    }
    single<com.mine.minechat.core.domain.session.AgentCommands> {
        com.mine.minechat.core.runtime.RuntimeAgentCommands(get(), get(), get(), get(), get(), get(), get(), get())
    }
    single<com.mine.minechat.core.domain.session.AgentQueries> { com.mine.minechat.core.runtime.RuntimeAgentQueries(get()) }
    single { com.mine.minechat.core.runtime.RuntimeInteractions(get(), get(), get()) }
    single<com.mine.minechat.core.domain.session.AgentInteractions> { get<com.mine.minechat.core.runtime.RuntimeInteractions>() }
    single { SessionLifecycle(get(), get(), get(), get(), get(), get(), get()) }
    single<SessionLifecycleCommands> { get<SessionLifecycle>() }
    single {
        com.mine.minechat.core.domain.assistant.AssistantDeletion(get(), get(), get(), get(), get(), get(),
            withCascadeStopped = get<SessionLifecycle>()::withStoppedAssistantSessions)
    }
    single<WorkspaceRebinder> { WorkspaceBindingService(get(), get(), get(), get()) }
    single<AutomationTurnPort> { RuntimeAutomationTurns(get()) }
    single<BackgroundResultSink> { get<com.mine.minechat.core.runtime.RuntimeBackgroundDelivery>() }
    single { RuntimeBackgroundDelivery(get(), get(), get<RuntimeScope>().value) }
    single<SessionTurnService> {
        val runtime = get<AgentRuntime>()
        object : SessionTurnService {
            override fun startExecution(request: SessionTurnRequest): String? {
                if (request.input.isEmpty()) return null
                return runtime.kernel.submitIfIdle(TurnRequest.Subagent(request.sessionId, request))?.value
            }

            override fun isRunning(sessionId: String) = runtime.kernel.observe(sessionId).value.state == com.mine.minechat.core.kernel.SessionState.RUNNING

            override fun cancel(sessionId: String) {
                runtime.kernel.cancelSession(sessionId)
            }
        }
    }
}
