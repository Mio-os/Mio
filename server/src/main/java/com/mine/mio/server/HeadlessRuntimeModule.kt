package com.mine.mio.server

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.orchestrate.ChatGenerationRunner
import com.mine.mio.core.agent.orchestrate.ContextBudgetImpl
import com.mine.mio.core.agent.orchestrate.InterventionStepStore
import com.mine.mio.core.agent.orchestrate.SessionTaskResolverImpl
import com.mine.mio.core.agent.orchestrate.SubagentTurnRunner
import com.mine.mio.core.automation.engine.AutomationOrchestrator
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.assistant.AssistantDeletion
import com.mine.mio.core.domain.automation.AutomationEventPort
import com.mine.mio.core.domain.automation.AutomationTurnPort
import com.mine.mio.core.domain.automation.ManualAutomation
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.repository.generation.VideoTasks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.mine.mio.core.domain.media.JvmMediaCodec
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.domain.repository.FlowTaskProgress
import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.SystemPermissionGateway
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
import com.mine.mio.core.domain.tool.KeepAliveControl
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.PluginConfigAndProviderApi
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginHostExtendedApi
import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginRuntimeAdapter
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.core.domain.tool.PluginSystemApi
import com.mine.mio.core.domain.tool.PluginVoiceApi
import com.mine.mio.core.domain.tool.PluginWorkspaceApi
import com.mine.mio.core.domain.tool.QuestionBus
import com.mine.mio.core.domain.tool.QuestionBusImpl
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.SubagentLiveBus
import com.mine.mio.core.domain.tool.TodoListStore
import com.mine.mio.core.domain.toolloop.ToolLoopCompactor
import com.mine.mio.core.domain.voice.SpeechService
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.domain.workspace.WorkspaceSkillSource
import com.mine.mio.core.flow.execution.FlowTaskLive
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.FileKernelStore
import com.mine.mio.core.kernel.KernelHistoryRuns
import com.mine.mio.core.kernel.KernelStore
import com.mine.mio.core.model.AutomationEvent
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.plugin.NodeJsSandboxEngine
import com.mine.mio.core.plugin.PluginJsEngine
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.plugin.PluginRuntimeBridge
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.repository.SpeechSoundCacheImpl
import com.mine.mio.core.runtime.AgentRuntime
import com.mine.mio.core.runtime.AgentRuntimeFactory
import com.mine.mio.core.runtime.CompositeBackgroundJobCenter
import com.mine.mio.core.runtime.HeadlessBootstrap
import com.mine.mio.core.runtime.PluginConfigAndProviderApiImpl
import com.mine.mio.core.runtime.PluginDaemonRunner
import com.mine.mio.core.runtime.PluginHostApiImpl
import com.mine.mio.core.runtime.PluginHostExtendedApiImpl
import com.mine.mio.core.runtime.PluginMediaApiImpl
import com.mine.mio.core.runtime.PluginSystemApiImpl
import com.mine.mio.core.runtime.PluginVoiceApiImpl
import com.mine.mio.core.runtime.PluginWorkspaceApiImpl
import com.mine.mio.core.runtime.RuntimeAgentCommands
import com.mine.mio.core.runtime.RuntimeAgentQueries
import com.mine.mio.core.runtime.RuntimeAutomationTurns
import com.mine.mio.core.runtime.RuntimeBackgroundDelivery
import com.mine.mio.core.runtime.RuntimeInteractions
import com.mine.mio.core.runtime.RuntimePresentation
import com.mine.mio.core.runtime.RuntimeSessionSend
import com.mine.mio.core.runtime.RuntimeTimeline
import com.mine.mio.core.runtime.SessionLifecycle
import com.mine.mio.core.runtime.WorkspaceBindingService
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.session.JsonlSessionLog
import com.mine.mio.core.session.JsonlSessionRecorder
import com.mine.mio.core.session.PromptSnapshotStore
import com.mine.mio.core.session.SessionRecorder
import com.mine.mio.core.skill.BundledSkillRoot
import com.mine.mio.core.skill.ProjectSkills
import com.mine.mio.core.skill.SkillRepositoryImpl
import com.mine.mio.core.tools.local.MediaJobProvider
import com.mine.mio.core.tools.mcp.McpBackgroundTaskManager
import com.mine.mio.core.workenv.tool.WorkEnvJobProvider
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.module.Module
import org.koin.dsl.module

internal class ServerRuntimeScopes {
    val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

internal fun headlessRuntimeModule(filesDir: File, cacheDir: File): Module = module {
    single { ServerRuntimeScopes() }
    single<PlatformMediaCodec> { JvmMediaCodec }
    single { ChatSelection(get(), get()) }
    single { TodoListStore(File(filesDir, "todo"), get<ServerRuntimeScopes>().ioScope) }
    single<com.mine.mio.core.domain.tool.SessionTodoSource> { get<TodoListStore>() }
    single { SubagentLiveBus() }
    single<QuestionBus> { QuestionBusImpl { root -> get<SessionPermissions>().hasInteractionHost(root) } }
    single { SpeechService(tts = get(), asr = get(), cache = SpeechSoundCacheImpl(cacheDir)) }
    single<MobileStatusRepository> { HeadlessMobileStatusRepository }
    single<SystemPermissionGateway> { HeadlessSystemPermissionGateway }
    single<KeepAliveControl> { HeadlessKeepAliveControl }

    single<KernelStore> {
        FileKernelStore(File(filesDir, "session-log"), get<ServerRuntimeScopes>().runtimeScope, terminals = get())
    }
    single { RuntimeTimeline() }
    single<RuntimeTimelineUpdates> { get<RuntimeTimeline>() }
    single { GreetingSeeder(get(), get()) }
    single { FlowTaskLive() }
    single<FlowTaskProgress> { get<FlowTaskLive>() }
    single<SessionTaskResolver> { SessionTaskResolverImpl(get(), get()) }
    single<ContextBudget> {
        val engine = ContextCompressor(get(), get(), get())
        ContextBudgetImpl(get(), get(), get(), get(), engine::compress)
    }
    single { ChatPromptAssembler(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    single { InterventionStepStore(File(filesDir, "session-log/interventions")) }
    single<SessionRecorder> {
        val root = File(filesDir, "session-log")
        JsonlSessionRecorder(
            sink = JsonlSessionLog(root, get<ServerRuntimeScopes>().ioScope),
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
        SubagentTurnRunner(
            modelRepo = get(), providerRepo = get(), chatStreamRepo = get(),
            toolCatalog = lazy { koin.get() }, toolDispatcher = lazy { koin.get() },
            toolDescriptionRepo = get(), mcpServerRepo = get(), revealRegistry = get(),
            promptAssembler = get(), messageRepo = get(), sessionRepo = get(), resolver = get(),
            settingsRepo = get(), postReceipt = get<AgentKernel>()::postSubagentReceipt, recorder = get(),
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
        get<AgentRuntimeFactory>().create(
            scope = get<ServerRuntimeScopes>().runtimeScope,
            store = get(),
            runner = { inboxFor ->
                ChatGenerationRunner(
                    modelRepo = koin.get(), providerRepo = koin.get(), chatStreamRepo = koin.get(),
                    toolCatalog = koin.get(), toolDispatcher = koin.get(), toolDescriptionRepo = koin.get(),
                    mcpServerRepo = koin.get(), revealRegistry = koin.get(), promptAssembler = koin.get(),
                    compactor = ToolLoopCompactor(ContextCompressor(koin.get(), koin.get(), koin.get(), timeoutMs = 120_000), koin.get()),
                    stepStore = koin.get(), recorder = koin.get(), inboxFor = inboxFor,
                    hooks = koin.get(), roundAutomation = koin.get(),
                )
            },
            subagent = { koin.get() },
            deleteSession = { _, sid -> koin.get<SessionLifecycleCommands>().deleteSessions(listOf(sid)) },
        )
    }
    single<HistoryRuns> { KernelHistoryRuns(get()) }
    single<AgentKernel> { get<AgentRuntime>().kernel }
    single<SessionSendCommands> { RuntimeSessionSend(get(), get(), get()) }
    single { RuntimeInteractions(get(), get(), get()) }
    single<AgentInteractions> { get<RuntimeInteractions>() }
    single<AgentPresentation> {
        RuntimePresentation(get(), get<RuntimeInteractions>()::awaitingConfirmation, get<RuntimeAutomationTurns>().activeRuns)
    }
    single<AgentCommands> { RuntimeAgentCommands(get(), get(), get(), get(), get(), get(), get(), get()) }
    single<AgentQueries> { RuntimeAgentQueries(get()) }
    single { SessionLifecycle(get(), get(), get(), get(), get(), get(), get(), get()) }
    single<SessionLifecycleCommands> { get<SessionLifecycle>() }
    single {
        AssistantDeletion(get(), get(), get(), get(), get(), get(), withCascadeStopped = get<SessionLifecycle>()::withStoppedAssistantSessions)
    }
    single<WorkspaceRebinder> { WorkspaceBindingService(get(), get(), get(), get()) }
    single { RuntimeAutomationTurns(get()) }
    single<AutomationTurnPort> { get<RuntimeAutomationTurns>() }
    single {
        val automationEvents = lazy { get<AutomationEventPort>() }
        val pluginOutputs = lazy { get<PluginDaemonRunner>() }
        RuntimeBackgroundDelivery(
            runtime = get(),
            sessions = get(),
            scope = get<ServerRuntimeScopes>().runtimeScope,
            observers = listOf(
                BackgroundEventObserver { event -> pluginOutputs.value.notifyBackgroundResult(event) },
                BackgroundEventObserver { event ->
                    if (event.source == AgentEvent.Source.BACKGROUND) {
                        automationEvents.value.emit(AutomationEvent.JOB_FINISHED, event.sessionId.ifBlank { null })
                    }
                },
            ),
        )
    }
    single<BackgroundResultSink> { get<RuntimeBackgroundDelivery>() }
    single<BackgroundJobCenter> {
        CompositeBackgroundJobCenter(
            providers = listOf(
                get<WorkEnvJobProvider>(),
                get<McpBackgroundTaskManager>(),
                get<MediaJobProvider>(),
            ),
            scope = get<ServerRuntimeScopes>().runtimeScope,
        )
    }
    single<SessionTurnService> {
        val runtime = get<AgentRuntime>()
        object : SessionTurnService {
            override fun startExecution(request: SessionTurnRequest): String? =
                if (request.input.isEmpty()) null
                else runtime.kernel.tryStartIfIdle(TurnRequest.Subagent(request.sessionId, request))?.value
            override fun isRunning(sessionId: String) = runtime.kernel.observe(sessionId).value.isBusy
            override fun cancel(sessionId: String) { runtime.kernel.cancelSession(sessionId) }
        }
    }

    single<PluginJsEngine> { NodeJsSandboxEngine() }
    single {
        val koin = getKoin()
        PluginManager(
            pluginsDir = File(filesDir, "plugins"),
            devEnvsRoot = File(filesDir, "workenv/envs"),
            httpClient = ServerPluginHttpClient(get()),
            hostApiProvider = { koin.get<PluginHostApi>() },
            webSocketClient = ServerPluginWebSocketClient(get()),
            jsEngine = get(),
        )
    }
    single<PluginStore> { get<PluginManager>() }
    single<SkillRepository> {
        SkillRepositoryImpl(
            skillsDir = File(filesDir, "skills"),
            bundledRoots = {
                get<PluginManager>().enabledSkillDirs().map {
                    BundledSkillRoot("plugin:${it.pluginId}", "插件「${it.pluginName}」", it.skillsDir)
                }
            },
        )
    }
    single<WorkspaceSkillSource> { ProjectSkills() }
    single<PluginRuntimeAdapter> { PluginRuntimeBridge(get(), get<ServerRuntimeScopes>().runtimeScope) }
    single {
        PluginDaemonRunner(
            adapter = get(),
            runtime = get(),
            messages = get(),
            scope = get<ServerRuntimeScopes>().runtimeScope,
            onActivePluginsChanged = {},
        )
    }
    single<PluginRuntimeStatusProvider> { get<PluginDaemonRunner>() }
    single<PluginHostExtendedApi> {
        val koin = getKoin()
        PluginHostExtendedApiImpl(get(), get(), get(), get(), get(), get(), get(), lazy { koin.get() }, lazy { koin.get() })
    }
    single<PluginMediaApi> { PluginMediaApiImpl(get(), get()) }
    single<PluginVoiceApi> { PluginVoiceApiImpl(get(), get(), get()) }
    single<PluginWorkspaceApi> {
        val koin = getKoin()
        PluginWorkspaceApiImpl(get(), get(), get(), get(), get(), get(), get(), get()) { taskId, sid ->
            koin.get<ManualAutomation>().start(taskId, sid)
        }
    }
    single<PluginConfigAndProviderApi> {
        PluginConfigAndProviderApiImpl(get(), get(), get(), get(), get(), get(), get(), get(), get()) { id ->
            get<McpToolRegistry>().invalidate(id)
        }
    }
    single<PluginSystemApi> {
        PluginSystemApiImpl(get(), File(filesDir, "plugin-backups"), get(), get(), get(), get(), get()) { emptyList() }
    }
    single<PluginHostApi> {
        val koin = getKoin()
        PluginHostApiImpl(
            sessions = get(), assistants = get(), messages = get(), models = get(), runtime = get(),
            fallbackModelId = { koin.get<ChatSelection>().currentModelId.value.ifBlank { null } },
            onRunSubmitted = { runId, sid, pid -> koin.get<PluginDaemonRunner>().registerPluginRun(runId, sid, pid) },
            onRunSubmitFailed = { runId, sid -> koin.get<PluginDaemonRunner>().unregisterPluginRun(runId, sid) },
            onSessionDeleted = { sid -> koin.get<PluginDaemonRunner>().notifySessionDeleted(sid) },
            deleteSessionCascade = { sid -> koin.get<SessionLifecycleCommands>().deleteSessions(listOf(sid)) },
            deleteAssistantCascade = { aid -> koin.get<AssistantDeletion>().delete(aid) },
            extended = get(), media = get(), voice = get(), workspace = get(), configAndProviders = get(), system = get(),
        )
    }
    single {
        val koin = getKoin()
        HeadlessBootstrap(
            providerRepo = get(), assistantRepo = get(), presetRepo = get(), sessionRepo = get(),
            settingsRepo = get(), selection = get(), selectionStore = get(), memoryEffects = get(),
            automationRepo = get(), runtime = get(),
            onRuntimeReady = {
                koin.get<RuntimeBackgroundDelivery>()
                koin.get<AutomationOrchestrator>().reconcileDeliveries()
                koin.get<TimeTriggerEngine>().start()
                koin.get<AutomationOrchestrator>().evaluateRoundsColdStart()
                val ioScope = koin.get<ServerRuntimeScopes>().ioScope
                ioScope.launch { runCatching { koin.get<ComfyImageJobs>().run() } }
                ioScope.launch { runHeadlessVideoQueue(koin.get<VideoTasks>()) }
            },
        )
    }
    single {
        MioServerServices(
            providers = get(),
            models = get(),
            assistants = get(),
            sessions = get(),
            messages = get(),
            config = get(),
            selection = get(),
            sessionFork = get(),
            agentCommands = get(),
            agentQueries = get(),
            agentInteractions = get(),
            agentPresentation = get(),
            runtimeTimelineUpdates = get(),
            sessionPermissions = get(),
            todos = get(),
            sessionSend = get(),
            sessionLifecycle = get(),
            workEnvs = get(),
            workEnvFiles = get(),
            knowledgeBases = get(),
            knowledgeIndex = get(),
            memory = get(),
            presets = get(),
            worldBooks = get(),
            regexes = get(),
            regexGroups = get(),
            skills = get(),
            mcpServers = get(),
            toolSettings = get(),
            toolDescriptions = get(),
            flows = get(),
            flowExecutions = get(),
            automations = get(),
            media = get(),
            usageStats = get(),
            storageStats = get(),
            remoteModels = get(),
            chatStream = get(),
            linuxEnv = get(),
            dataBackup = get(),
            storageCleaner = get(),
            attachments = get(),
            webSearchSettings = get(),
            webSearch = get(),
            networkLogs = get(),
            sessionLogs = get(),
            plugins = get(),
            pluginRuntimeStatus = get(),
            voiceProfiles = get(),
            asr = get(),
            tts = get(),
            geminiVoices = get(),
            advancedImageProfiles = get(),
            videoProfiles = get(),
            imageGeneration = get(),
            advancedImageGeneration = get(),
            comfyDefinitions = get(),
            comfyProfileTest = get(),
            comfyImageJobs = get(),
            videoGeneration = get(),
        )
    }
}

private suspend fun runHeadlessVideoQueue(queue: VideoTasks) {
    while (currentCoroutineContext().isActive) {
        try {
            val due = queue.next.first()
            if (due == null) {
                queue.next.first { it != null }
                continue
            }
            val wait = due - System.currentTimeMillis()
            when {
                MaintenanceGate.isActive() -> delay(5_000L)
                wait > 0 -> withTimeoutOrNull(wait) { queue.next.first { it != due } }
                else -> queue.processDue(online = true)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            delay(10_000L)
        }
    }
}
