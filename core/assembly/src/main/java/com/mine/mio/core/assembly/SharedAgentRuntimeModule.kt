package com.mine.mio.core.assembly

import com.mine.mio.core.agent.AgentInbox
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.orchestrate.ChatGenerationRunner
import com.mine.mio.core.agent.orchestrate.ContextBudgetImpl
import com.mine.mio.core.agent.orchestrate.MemoryExtractionTurnHook
import com.mine.mio.core.agent.orchestrate.RoundAutomationTurnHook
import com.mine.mio.core.agent.orchestrate.SessionTaskResolverImpl
import com.mine.mio.core.agent.orchestrate.SubagentTurnRunner
import com.mine.mio.core.agent.pendingInputMessage
import com.mine.mio.core.agent.pendingInputPreview
import com.mine.mio.core.domain.assistant.AssistantDeletion
import com.mine.mio.core.domain.automation.AutomationEventPort
import com.mine.mio.core.domain.automation.AutomationTurnPort
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.session.HistoryRuns
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.domain.session.SessionLifecycleCommands
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.domain.session.SessionTaskResolver
import com.mine.mio.core.domain.session.SessionTurnRequest
import com.mine.mio.core.domain.session.SessionTurnService
import com.mine.mio.core.domain.task.ContextCompressor
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundEventObserver
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.GoalAccess
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.FileKernelStore
import com.mine.mio.core.kernel.KernelHistoryRuns
import com.mine.mio.core.kernel.KernelStore
import com.mine.mio.core.model.AutomationEvent
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.runtime.AgentRuntime
import com.mine.mio.core.runtime.AgentRuntimeFactory
import com.mine.mio.core.runtime.CompositeBackgroundJobCenter
import com.mine.mio.core.runtime.PluginDaemonRunner
import com.mine.mio.core.runtime.RuntimeAgentCommands
import com.mine.mio.core.runtime.RuntimeAgentQueries
import com.mine.mio.core.runtime.RuntimeAutomationTurns
import com.mine.mio.core.runtime.RuntimeBackgroundDelivery
import com.mine.mio.core.runtime.RuntimeInteractions
import com.mine.mio.core.runtime.RuntimePresentation
import com.mine.mio.core.runtime.RuntimeSessionSend
import com.mine.mio.core.runtime.RuntimeTimeline
import com.mine.mio.core.runtime.SessionLifecycle
import com.mine.mio.core.runtime.SubagentSupervisor
import com.mine.mio.core.runtime.WorkspaceBindingService
import com.mine.mio.core.session.JsonlSessionLog
import com.mine.mio.core.session.JsonlSessionRecorder
import com.mine.mio.core.session.PromptSnapshotStore
import com.mine.mio.core.session.SessionRecorder
import com.mine.mio.core.tools.local.MediaJobProvider
import com.mine.mio.core.tools.mcp.McpBackgroundTaskManager
import com.mine.mio.core.workenv.tool.WorkEnvJobProvider
import java.io.File
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.scope.Scope
import org.koin.dsl.module

/**
 * 跨平台统一 Agent 内核运行时 Koin 模块（Android / Windows / Linux 唯一真相）：
 * 所有实现同时以具体类与接口委托注册，既满足直连节点（`:server`），也无缝支持 `BackendRouter` 热切换（`:app`）。
 * [localQualifier] 非空时（Android 传入 `named("local_backend")`），内核与后台运行时固定绑定本机仓，杜绝远端串台。
 */
fun sharedAgentRuntimeModule(
    localQualifier: Qualifier? = null,
    harnessManifest: com.mine.mio.core.domain.harness.HarnessManifest = defaultBuiltinHarnessManifest(),
    filesDir: Scope.() -> File,
): Module = module {
    single { MioCoreScopes() }
    single<KernelStore> {
        FileKernelStore(File(filesDir(), "session-log"), get<MioCoreScopes>().runtimeScope, terminals = get())
    }
    single { RuntimeTimeline() }
    bindDual<RuntimeTimelineUpdates, RuntimeTimeline>()
    single { GreetingSeeder(get(), get()) }
    if (localQualifier != null) {
        single(localQualifier) { GreetingSeeder(local(localQualifier), local(localQualifier)) }
    }
    single<SessionTaskResolver> { SessionTaskResolverImpl(local(localQualifier), local(localQualifier)) }
    single<com.mine.mio.core.domain.context.ContextViewStore> {
        com.mine.mio.core.session.FileContextViewStore(File(filesDir(), "context-views"))
    }
    single { com.mine.mio.core.domain.task.PreCompactionCache() }
    single {
        val koin = getKoin()
        val engine = ContextCompressor(get(localQualifier), get(localQualifier), get(localQualifier))
        ContextBudgetImpl(
            sessionRepo = get(localQualifier),
            modelRepo = get(localQualifier),
            messageRepo = get(localQualifier),
            settingsRepo = get(localQualifier),
            compress = engine::compress,
            pipelineRegistry = get(),
            preCompactionCache = get(),
            inlineCompress = { plan, assistant, sid, cfg, locale ->
                val model = koin.get<com.mine.mio.core.domain.repository.ModelRepository>(localQualifier).getById(plan.modelId)
                if (model == null) com.mine.mio.core.domain.task.CompressionOutcome.Failed("压缩模型已不存在")
                else {
                    val assembled = koin.get<ChatPromptAssembler>().assemble(
                        assistant, cfg, model.wireId, plan.foldedMessages, emptyList(), sid,
                    )
                    engine.compressInlineWithPrefix(assembled.messages, emptyList(), plan.modelId, plan.targetTokens, locale)
                }
            },
            contextViewStore = get(),
            onCompacted = { sid -> koin.get<RuntimeTimeline>().changed(sid) },
        )
    }
    single<ContextBudget> { get<ContextBudgetImpl>() }
    single {
        val koin = getKoin()
        ChatPromptAssembler(
            presetRepo = get(localQualifier),
            settingsRepo = get(localQualifier),
            modelRepo = get(localQualifier),
            memoryRepo = get(localQualifier),
            skillRepo = get(localQualifier),
            sessionRepo = get(localQualifier),
            workspaceSource = get(),
            workspaceSkills = get(),
            automation = get(localQualifier),
            contextViewStore = get(),
            pipelineRegistryProvider = { koin.getOrNull() },
            harnessEventsProvider = { koin.getOrNull() },
            macroProvidersProvider = { koin.getOrNull() },
            flowHub = koin.getOrNull() ?: FlowTelemetryHub.shared,
        )
    }
    single<SessionRecorder> {
        val root = File(filesDir(), "session-log")
        JsonlSessionRecorder(
            sink = JsonlSessionLog(root, get<MioCoreScopes>().ioScope),
            snapshots = PromptSnapshotStore(root),
        )
    }
    single<GoalAccess> {
        object : GoalAccess {
            private fun access(sessionId: String) = get<AgentKernel>().goalFor(sessionId)
            override fun get(sessionId: String) = access(sessionId).get(sessionId)
            override fun context(sessionId: String) = access(sessionId).context(sessionId)
            override fun set(sessionId: String, goal: Goal?, context: RunContext) = access(sessionId).set(sessionId, goal, context)
            override fun set(sessionId: String, goal: Goal?) = access(sessionId).set(sessionId, goal)
            override fun compareAndSet(sessionId: String, expected: Goal, updated: Goal) =
                access(sessionId).compareAndSet(sessionId, expected, updated)
        }
    }
    single {
        val koin = getKoin()
        SubagentSupervisor(
            snapshotDir = File(filesDir(), "subagents"),
            sessions = get(localQualifier),
            messages = get(localQualifier),
            timeline = get(),
            isStillRunning = { id -> koin.get<AgentKernel>().observe(id).value.isBusy },
            isAwaitingApproval = { _, parentId -> koin.get<RuntimeInteractions>().isAwaitingConfirmationNow(parentId) },
        )
    }
    single {
        val koin = getKoin()
        SubagentTurnRunner(
            modelRepo = get(localQualifier),
            providerRepo = get(localQualifier),
            chatStreamRepo = get(localQualifier),
            toolCatalog = lazy { koin.get(localQualifier) },
            toolDispatcher = lazy { koin.get() },
            toolDescriptionRepo = get(localQualifier),
            mcpServerRepo = get(localQualifier),
            revealRegistry = get(),
            promptAssembler = get(),
            messageRepo = get(localQualifier),
            sessionRepo = get(localQualifier),
            resolver = get(),
            settingsRepo = get(localQualifier),
            postReceipt = get<AgentKernel>()::postSubagentReceipt,
            recorder = get(),
            inboxFor = { id -> AgentInbox(sharedQueue = koin.get<AgentKernel>().inboxFor(id)) },
            lifecycleObserver = koin.get<SubagentSupervisor>(),
            hooks = koin.get(),
            pipelineRegistry = koin.get(),
            compactionPolicyProvider = {
                koin.getOrNull<com.mine.mio.core.domain.harness.HarnessContext>()
                    ?.serviceOrNull(com.mine.mio.core.agent.runtime.StepCompactionPolicy.SERVICE_KEY)
            },
            executionConfigProvider = {
                koin.getOrNull<com.mine.mio.core.domain.harness.HarnessContext>()
                    ?.serviceOrNull(com.mine.mio.core.agent.orchestrate.SubagentExecutionConfig.SERVICE_KEY)
            },
            flowHub = koin.getOrNull() ?: FlowTelemetryHub.shared,
        )
    }
    single { buildDefaultSlashCommandRegistry(getKoin(), localQualifier) }
    if (localQualifier != null) {
        single(localQualifier) { buildDefaultSlashCommandRegistry(getKoin(), localQualifier) }
    }
    single { buildDefaultHarnessContext(getKoin(), localQualifier, harnessManifest) }
    single { get<com.mine.mio.core.domain.harness.HarnessContext>().pipelineRegistry }
    single { get<com.mine.mio.core.domain.harness.HarnessContext>().events }
    single { get<com.mine.mio.core.domain.harness.HarnessContext>().services }
    single { get<com.mine.mio.core.domain.harness.HarnessContext>().dynamicTools }
    single { get<com.mine.mio.core.domain.harness.HarnessContext>().macroProviders }
    single {
        val koin = getKoin()
        AgentRuntimeFactory(
            sessions = get(localQualifier), assistants = get(localQualifier), messages = get(localQualifier), models = get(localQualifier),
            resolver = get(), budget = get(),
            recorder = get(), automationTasks = get(localQualifier), presets = get(localQualifier),
            automationEvents = get(), timeline = get(), greetings = get(localQualifier),
            pipelineRegistry = get(), harnessContext = get(), configs = get(localQualifier),
            flowHub = getOrNull() ?: FlowTelemetryHub.shared,
        )
    }
    single<com.mine.mio.core.domain.workspace.WorkspaceHookLoader> {
        com.mine.mio.core.workenv.WorkEnvWorkspaceHookLoader(
            engine = get(),
            trustStore = getOrNull(),
        )
    }
    single {
        val koin = getKoin()
        get<AgentRuntimeFactory>().create(
            scope = get<MioCoreScopes>().runtimeScope,
            store = get(),
            runner = { inboxFor ->
                ChatGenerationRunner(
                    modelRepo = koin.get(localQualifier), providerRepo = koin.get(localQualifier), chatStreamRepo = koin.get(localQualifier),
                    toolCatalog = koin.get(localQualifier), toolDispatcher = koin.get(), toolDescriptionRepo = koin.get(localQualifier),
                    mcpServerRepo = koin.get(localQualifier), revealRegistry = koin.get(), promptAssembler = koin.get(),
                    compactor = ToolLoopCompactor(
                        ContextCompressor(koin.get(localQualifier), koin.get(localQualifier), koin.get(localQualifier), timeoutMs = 120_000),
                        koin.get(localQualifier),
                    ),
                    recorder = koin.get(), inboxFor = inboxFor, hooks = koin.get(), pipelineRegistry = koin.get(),
                    compactionPolicyProvider = {
                        koin.getOrNull<com.mine.mio.core.domain.harness.HarnessContext>()
                            ?.serviceOrNull(com.mine.mio.core.agent.runtime.StepCompactionPolicy.SERVICE_KEY)
                    },
                    workspaceHookLoader = koin.getOrNull(),
                    flowHub = koin.getOrNull() ?: FlowTelemetryHub.shared,
                )
            },
            subagent = { koin.get() },
            deleteSession = { _, sid -> koin.get<SessionLifecycleCommands>(localQualifier).deleteSessions(listOf(sid)) },
        )
    }
    single<HistoryRuns> { KernelHistoryRuns(get()) }
    single<AgentKernel> { get<AgentRuntime>().kernel }
    single {
        RuntimeSessionSend(
            runtime = get(),
            sessions = local(localQualifier),
            assistants = local(localQualifier),
            configs = local(localQualifier),
        )
    }
    bindDual<SessionSendCommands, RuntimeSessionSend>()
    single {
        RuntimeInteractions(
            sessions = local(localQualifier),
            questions = get(),
            permissions = local(localQualifier),
        )
    }
    bindDual<AgentInteractions, RuntimeInteractions>()
    single {
        RuntimePresentation(get(), get<RuntimeInteractions>()::awaitingConfirmation, get<RuntimeAutomationTurns>().activeRuns)
    }
    bindDual<AgentPresentation, RuntimePresentation>()
    single {
        RuntimeAgentCommands(
            runtime = get(),
            sessions = local(localQualifier),
            messages = local(localQualifier),
            assistants = local(localQualifier),
            resolver = get(),
            budget = get(),
            assembler = get(),
            timeline = get(),
            configs = local(localQualifier),
        )
    }
    bindDual<AgentCommands, RuntimeAgentCommands>()
    single { RuntimeAgentQueries(get()) }
    bindDual<AgentQueries, RuntimeAgentQueries>()
    single {
        SessionLifecycle(
            runtime = get(),
            sessions = local(localQualifier),
            memory = local(localQualifier),
            automation = local(localQualifier),
            todos = get(),
            timeline = get(),
            sessionRecorder = get(),
            pipelineRegistry = get(),
        )
    }
    bindDual<SessionLifecycleCommands, SessionLifecycle>()
    single {
        AssistantDeletion(
            assistantRepo = get(localQualifier),
            memoryRepo = get(localQualifier),
            sessionRepo = get(localQualifier),
            automation = get(localQualifier),
            todos = get(),
            selection = get(localQualifier),
            withCascadeStopped = get<SessionLifecycle>()::withStoppedAssistantSessions,
        )
    }
    if (localQualifier != null) {
        single(localQualifier) {
            AssistantDeletion(
                assistantRepo = get(localQualifier),
                memoryRepo = get(localQualifier),
                sessionRepo = get(localQualifier),
                automation = get(localQualifier),
                todos = get(),
                selection = get(localQualifier),
                withCascadeStopped = get<SessionLifecycle>()::withStoppedAssistantSessions,
            )
        }
    }
    single {
        WorkspaceBindingService(
            runtime = get(),
            sessions = get(localQualifier),
            assistants = get(localQualifier),
            workEnvs = get(localQualifier),
        )
    }
    single<WorkspaceRebinder>(localQualifier) { get<WorkspaceBindingService>() }
    single<WorkspaceRebinder> { get<WorkspaceBindingService>() }
    single { RuntimeAutomationTurns(get()) }
    single<AutomationTurnPort> { get<RuntimeAutomationTurns>() }
    single {
        val pluginOutputs = lazy { get<PluginDaemonRunner>() }
        val scheduleCancel = com.mine.mio.core.runtime.ScheduleEventCancelObserver(get(localQualifier))
        RuntimeBackgroundDelivery(
            runtime = get(),
            sessions = get(localQualifier),
            scope = get<MioCoreScopes>().runtimeScope,
            observers = listOf(
                BackgroundEventObserver { event -> pluginOutputs.value.notifyBackgroundResult(event) },
                scheduleCancel,
            ),
        )
    }
    single<BackgroundResultSink> { get<RuntimeBackgroundDelivery>() }
    single {
        CompositeBackgroundJobCenter(
            initialProviders = listOf(
                get<WorkEnvJobProvider>(),
                get<McpBackgroundTaskManager>(),
                get<MediaJobProvider>(),
            ),
            scope = get<MioCoreScopes>().runtimeScope,
        ).also { center ->
            getOrNull<com.mine.mio.core.domain.harness.HarnessContext>()
                ?.provide(com.mine.mio.core.domain.tool.MutableBackgroundJobCenter.SERVICE_KEY, center)
        }
    }
    single<com.mine.mio.core.domain.tool.MutableBackgroundJobCenter> { get<CompositeBackgroundJobCenter>() }
    bindDual<BackgroundJobCenter, CompositeBackgroundJobCenter>()
    single<SessionTurnService> {
        val runtime = get<AgentRuntime>()
        object : SessionTurnService {
            override fun startExecution(request: SessionTurnRequest): String? =
                if (request.input.isEmpty()) null
                else runtime.kernel.tryStartIfIdle(TurnRequest.Subagent(request.sessionId, request))?.value
            override fun isRunning(sessionId: String) = runtime.kernel.observe(sessionId).value.isBusy
            override fun steer(sessionId: String, parts: List<ChatMessagePart>, preview: String): Boolean {
                if (parts.isEmpty() || !isRunning(sessionId)) return false
                runtime.kernel.inboxFor(sessionId).offerSteer(
                    message = pendingInputMessage(parts),
                    preview = preview.ifBlank { pendingInputPreview(parts) },
                    parts = parts,
                    source = RunSource.SUBAGENT,
                )
                return true
            }
            override fun cancel(sessionId: String) {
                runtime.kernel.cancelSession(sessionId)
            }
        }
    }
}
