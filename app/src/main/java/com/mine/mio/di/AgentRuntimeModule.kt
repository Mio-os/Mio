package com.mine.mio.di

import android.content.Context
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.orchestrate.ChatGenerationRunner
import com.mine.mio.core.domain.automation.AutomationTurnPort
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.domain.session.SessionLifecycleCommands
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.domain.session.SessionTurnService
import com.mine.mio.core.domain.task.ContextCompressor
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.FileKernelStore
import com.mine.mio.core.kernel.KernelStore
import com.mine.mio.core.runtime.AgentRuntime
import com.mine.mio.core.runtime.AgentRuntimeFactory
import com.mine.mio.core.runtime.RuntimeAutomationTurns
import com.mine.mio.core.runtime.RuntimeBackgroundDelivery
import com.mine.mio.core.runtime.RuntimeSessionSend
import com.mine.mio.core.runtime.RuntimeTimeline
import com.mine.mio.core.runtime.SessionLifecycle
import com.mine.mio.core.runtime.WorkspaceBindingService
import com.mine.mio.core.session.JsonlSessionLog
import com.mine.mio.core.session.JsonlSessionRecorder
import com.mine.mio.core.session.PromptSnapshotStore
import com.mine.mio.core.session.SessionRecorder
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
    single { com.mine.mio.core.flow.execution.FlowTaskLive() }
    single<com.mine.mio.core.domain.repository.FlowTaskProgress> { get<com.mine.mio.core.flow.execution.FlowTaskLive>() }
    // 会话任务解析口（T9.1，服务化方案）：会话 + 助手统一解析；执行体/程序化轮/子代理共用。
    single<com.mine.mio.core.domain.session.SessionTaskResolver> {
        com.mine.mio.core.agent.orchestrate.SessionTaskResolverImpl(get(), get())
    }
    // 上下文压缩决策口（T9.2，服务化方案）：判定 + 执行在 core:agent/orchestrate；引擎 = ContextCompressor。
    single<com.mine.mio.core.domain.session.ContextBudget> {
        val engine = com.mine.mio.core.domain.task.ContextCompressor(get(), get(), get())
        com.mine.mio.core.agent.orchestrate.ContextBudgetImpl(get(), get(), get(), get(), engine::compress)
    }
    // ST 组装管线接线面：各仓库 → PromptBuilder；Settings/Model 仓储供宏接线，Memory 仓储供记忆注入六宏，
    // Skill 仓储供 {{skill}} 技能目录宏（#72 M6 L1，只承载描述）。
    single {
        ChatPromptAssembler(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get())
    }
    // 会话事件日志：写口 filesDir/session-log 单写者顺序落盘，prompt 快照内容寻址；写失败静默不影响生成。
    single { com.mine.mio.core.agent.orchestrate.InterventionStepStore(File(androidContext().filesDir, "session-log/interventions")) }
    single<SessionRecorder> {
        val context: Context = get()
        val root = File(context.filesDir, "session-log")
        JsonlSessionRecorder(
            sink = JsonlSessionLog(root, CoroutineScope(SupervisorJob() + Dispatchers.IO)),
            snapshots = PromptSnapshotStore(root),
        )
    }
    // GoalAccess：工具 goal_set/goal_complete 与收口续跑共用（T9.4：内核是 app 单例，goalFor 不依赖执行体接线）。
    single<com.mine.mio.core.domain.tool.GoalAccess> {
        object : com.mine.mio.core.domain.tool.GoalAccess {
            private fun access(sessionId: String) = get<com.mine.mio.core.kernel.AgentKernel>().goalFor(sessionId)
            override fun get(sessionId: String) = access(sessionId).get(sessionId)
            override fun set(sessionId: String, goal: com.mine.mio.core.model.Goal?) = access(sessionId).set(sessionId, goal)
            override fun compareAndSet(sessionId: String, expected: com.mine.mio.core.model.Goal, updated: com.mine.mio.core.model.Goal) =
                access(sessionId).compareAndSet(sessionId, expected, updated)
        }
    }
    // 子代理回合管线（#81 T9.3 SubagentPipeline，core:agent/orchestrate）：resolve→generate→persist 与结算；
    // ToolCatalog/Dispatcher 用 lazy 断开构造环。
    single {
        val koin = getKoin()
        com.mine.mio.core.agent.orchestrate.SubagentTurnRunner(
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
            postReceipt = get<com.mine.mio.core.kernel.AgentKernel>()::postSubagentReceipt,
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
    single<com.mine.mio.core.domain.session.HistoryRuns> { com.mine.mio.core.kernel.KernelHistoryRuns(get()) }
    single<AgentKernel> { get<AgentRuntime>().kernel }
    single<SessionSendCommands> { RuntimeSessionSend(get(), get(), get()) }
    single<com.mine.mio.core.domain.session.AgentPresentation> {
        com.mine.mio.core.runtime.RuntimePresentation(get(), get<com.mine.mio.core.runtime.RuntimeInteractions>()::awaitingConfirmation, get<RuntimeAutomationTurns>().activeRuns)
    }
    single<com.mine.mio.core.domain.session.AgentCommands> {
        com.mine.mio.core.runtime.RuntimeAgentCommands(get(), get(), get(), get(), get(), get(), get(), get())
    }
    single<com.mine.mio.core.domain.session.AgentQueries> { com.mine.mio.core.runtime.RuntimeAgentQueries(get()) }
    single { com.mine.mio.core.runtime.RuntimeInteractions(get(), get(), get()) }
    single<com.mine.mio.core.domain.session.AgentInteractions> { get<com.mine.mio.core.runtime.RuntimeInteractions>() }
    single { SessionLifecycle(get(), get(), get(), get(), get(), get(), get(), get()) }
    single<SessionLifecycleCommands> { get<SessionLifecycle>() }
    single {
        com.mine.mio.core.domain.assistant.AssistantDeletion(get(), get(), get(), get(), get(), get(),
            withCascadeStopped = get<SessionLifecycle>()::withStoppedAssistantSessions)
    }
    single<WorkspaceRebinder> { WorkspaceBindingService(get(), get(), get(), get()) }
    single { RuntimeAutomationTurns(get()) }
    single<AutomationTurnPort> { get<RuntimeAutomationTurns>() }
    single<BackgroundResultSink> { get<com.mine.mio.core.runtime.RuntimeBackgroundDelivery>() }
    single {
        val automationEvents = lazy { get<com.mine.mio.core.domain.automation.AutomationEventPort>() }
        RuntimeBackgroundDelivery(
            runtime = get(),
            sessions = get(),
            scope = get<RuntimeScope>().value,
            observers = listOf(
                com.mine.mio.core.domain.tool.BackgroundEventObserver { event ->
                    if (event.source == com.mine.mio.core.domain.tool.AgentEvent.Source.BACKGROUND) {
                        automationEvents.value.emit(
                            com.mine.mio.core.model.AutomationEvent.JOB_FINISHED,
                            event.sessionId.ifBlank { null },
                        )
                    }
                },
            ),
        )
    }
    single<com.mine.mio.core.domain.tool.BackgroundJobCenter> {
        com.mine.mio.core.runtime.CompositeBackgroundJobCenter(
            providers = listOf(
                get<com.mine.mio.core.workenv.tool.WorkEnvJobProvider>(),
                get<com.mine.mio.core.tools.mcp.McpBackgroundTaskManager>(),
                get<com.mine.mio.core.tools.local.MediaJobProvider>(),
            ),
            scope = get<RuntimeScope>().value,
        )
    }
    single<com.mine.mio.core.domain.tool.PluginRuntimeAdapter> {
        com.mine.mio.core.plugin.PluginRuntimeBridge(get(), get<RuntimeScope>().value)
    }
    single {
        val appContext = androidContext()
        com.mine.mio.core.runtime.PluginDaemonRunner(
            adapter = get(),
            runtime = get(),
            messages = get(),
            scope = get<RuntimeScope>().value,
            onActivePluginsChanged = { count -> com.mine.mio.infra.MioDaemonService.sync(appContext, count) },
        )
    }
    single<com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider> { get<com.mine.mio.core.runtime.PluginDaemonRunner>() }
    single<com.mine.mio.core.domain.tool.PluginHostExtendedApi> {
        val koin = getKoin()
        com.mine.mio.core.runtime.PluginHostExtendedApiImpl(
            sessions = get(),
            memory = get(),
            knowledgeBases = get(),
            knowledgeIndex = get(),
            presets = get(),
            worldBooks = get(),
            regexes = get(),
            toolCatalog = lazy { koin.get() },
            toolDispatcher = lazy { koin.get() },
        )
    }
    single<com.mine.mio.core.domain.tool.PluginMediaApi> {
        com.mine.mio.core.runtime.PluginMediaApiImpl(get(), get())
    }
    single<com.mine.mio.core.domain.tool.PluginVoiceApi> {
        com.mine.mio.core.runtime.PluginVoiceApiImpl(get(), get(), get())
    }
    single<com.mine.mio.core.domain.tool.PluginWorkspaceApi> {
        val koin = getKoin()
        com.mine.mio.core.runtime.PluginWorkspaceApiImpl(
            workEnvs = get(),
            workEnvFiles = get(),
            flows = get(),
            flowExecutions = get(),
            automations = get(),
            skills = get(),
            sessionForks = get(),
            sessions = get(),
            triggerTask = { taskId, sid -> koin.get<com.mine.mio.core.domain.automation.ManualAutomation>().start(taskId, sid) },
        )
    }
    single<com.mine.mio.core.domain.tool.PluginHostApi> {
        val koin = getKoin()
        com.mine.mio.core.runtime.PluginHostApiImpl(
            sessions = get(),
            assistants = get(),
            messages = get(),
            models = get(),
            runtime = get(),
            fallbackModelId = { koin.get<com.mine.mio.core.domain.ChatSelection>().currentModelId.value.ifBlank { null } },
            onRunSubmitted = { runId, sessionId, pluginId ->
                koin.get<com.mine.mio.core.runtime.PluginDaemonRunner>().registerPluginRun(runId, sessionId, pluginId)
            },
            onSessionDeleted = { sessionId ->
                koin.get<com.mine.mio.core.runtime.PluginDaemonRunner>().notifySessionDeleted(sessionId)
            },
            deleteSessionCascade = { sessionId ->
                koin.get<SessionLifecycleCommands>().deleteSessions(listOf(sessionId))
            },
            extended = get(),
            media = get(),
            voice = get(),
            workspace = get(),
        )
    }
    single {
        com.mine.mio.infra.KeepAliveControlImpl(androidContext()) {
            get<com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider>()
                .statuses.value.values.count { it.state == com.mine.mio.core.domain.tool.PluginRuntimeStatus.State.RUNNING }
        }
    }
    single<com.mine.mio.core.domain.tool.KeepAliveControl> { get<com.mine.mio.infra.KeepAliveControlImpl>() }
    single<com.mine.mio.core.domain.repository.SystemPermissionGateway> {
        com.mine.mio.infra.SystemPermissionGatewayImpl(androidContext(), get())
    }
    single<SessionTurnService> {
        val runtime = get<AgentRuntime>()
        object : SessionTurnService {
            override fun startExecution(request: SessionTurnRequest): String? {
                if (request.input.isEmpty()) return null
                return runtime.kernel.submitIfIdle(TurnRequest.Subagent(request.sessionId, request))?.value
            }

            override fun isRunning(sessionId: String) = runtime.kernel.observe(sessionId).value.state == com.mine.mio.core.kernel.SessionState.RUNNING

            override fun cancel(sessionId: String) {
                runtime.kernel.cancelSession(sessionId)
            }
        }
    }
}
