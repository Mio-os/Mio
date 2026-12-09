package com.mine.mio.core.assembly

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.assistant.AssistantDeletion
import com.mine.mio.core.domain.automation.ManualAutomation
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.session.SessionLifecycleCommands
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
import com.mine.mio.core.domain.workspace.WorkspaceSkillSource
import com.mine.mio.core.plugin.PluginAgentHookBridge
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.plugin.PluginRuntimeBridge
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.runtime.PluginConfigAndProviderApiImpl
import com.mine.mio.core.runtime.PluginDaemonRunner
import com.mine.mio.core.runtime.PluginHostApiImpl
import com.mine.mio.core.runtime.PluginHostExtendedApiImpl
import com.mine.mio.core.runtime.PluginMediaApiImpl
import com.mine.mio.core.runtime.PluginSystemApiImpl
import com.mine.mio.core.runtime.PluginVoiceApiImpl
import com.mine.mio.core.runtime.PluginWorkspaceApiImpl
import com.mine.mio.core.runtime.UnifiedSignalBridge
import com.mine.mio.core.skill.BundledSkillRoot
import com.mine.mio.core.skill.ProjectSkills
import com.mine.mio.core.skill.SkillRepositoryImpl
import java.io.File
import kotlinx.coroutines.flow.first
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.module

/**
 * 跨平台统一插件引擎、技能仓库与全套 `mio.*` 宿主 API 装配（Android / Windows / Linux 唯一真相）。
 * 各宿主只需按需注入 `PluginJsEngine`（Android V8 沙箱或桌面自托管 Node 沙箱）与保活回调。
 * [localQualifier] 非空时（Android 传入 `named("local_backend")`），插件宿主 API 固定绑定本机仓，杜绝切远端节点后串台。
 */
fun sharedPluginAndSkillModule(
    filesDir: Scope.() -> File,
    onActivePluginsChanged: Scope.(Int) -> Unit = {},
    logcatReader: ((Int) -> List<String>)? = null,
    localQualifier: Qualifier? = null,
    platformBridge: Scope.() -> com.mine.mio.core.domain.tool.PluginHostPlatformBridge = {
        com.mine.mio.core.domain.tool.PluginHostPlatformBridge.Headless
    },
): Module = module {
    single {
        val koin = getKoin()
        val root = filesDir()
        PluginManager(
            pluginsDir = File(root, "plugins"),
            devEnvsRoot = File(root, "workenv/envs"),
            httpClient = OkHttpPluginHttpClient(get()),
            hostApiProvider = { koin.get<PluginHostApi>() },
            webSocketClient = OkHttpPluginWebSocketClient(get()),
            jsEngine = get(),
            harnessEventsProvider = { koin.getOrNull() },
        )
    }
    single<PluginStore>(named("local_backend")) { get<PluginManager>() }
    single<PluginStore> { get<PluginManager>() }
    single {
        SkillRepositoryImpl(
            skillsDir = File(filesDir(), "skills"),
            bundledRoots = {
                get<PluginManager>().enabledSkillDirs().map {
                    BundledSkillRoot(
                        namespace = "plugin:${it.pluginId}",
                        label = "插件「${it.pluginName}」",
                        dir = it.skillsDir,
                    )
                }
            },
        )
    }
    single<SkillRepository>(named("local_backend")) { get<SkillRepositoryImpl>() }
    single<SkillRepository> { get<SkillRepositoryImpl>() }
    single<com.mine.mio.core.domain.workspace.WorkspaceTrustStore> {
        com.mine.mio.core.skill.FileWorkspaceTrustStore(File(filesDir(), "workspace-trust.json"))
    }
    single<WorkspaceSkillSource> { ProjectSkills(get()) }
    single<PluginRuntimeAdapter> { PluginRuntimeBridge(get(), get<MioCoreScopes>().runtimeScope) }
    single {
        PluginAgentHookBridge(
            pluginManager = get(),
            registry = get(),
            scope = get<MioCoreScopes>().runtimeScope,
            harnessEvents = getOrNull(),
            macroProviders = getOrNull(),
        )
    }
    single { com.mine.mio.core.plugin.PluginSlashCommandBridge(get(), get(), get<MioCoreScopes>().runtimeScope) }
    single {
        PluginDaemonRunner(
            adapter = get(),
            runtime = get(),
            scope = get<MioCoreScopes>().runtimeScope,
            onActivePluginsChanged = { count -> onActivePluginsChanged(count) },
        )
    }
    single {
        UnifiedSignalBridge(
            registry = get(),
            daemon = get(),
            harnessEvents = getOrNull(),
        )
    }
    single<PluginRuntimeStatusProvider>(named("local_backend")) { get<PluginDaemonRunner>() }
    single<PluginRuntimeStatusProvider> { get<PluginDaemonRunner>() }
    single<PluginHostExtendedApi> {
        val koin = getKoin()
        PluginHostExtendedApiImpl(
            sessions = get(localQualifier),
            memory = get(localQualifier),
            knowledgeBases = get(localQualifier),
            knowledgeIndex = get(localQualifier),
            presets = get(localQualifier),
            regexes = get(localQualifier),
            toolCatalog = lazy { koin.get(localQualifier) },
            toolDispatcher = lazy { koin.get() },
        )
    }
    single<PluginMediaApi> { PluginMediaApiImpl(get(localQualifier), get(localQualifier)) }
    single<PluginVoiceApi> { PluginVoiceApiImpl(get(localQualifier), get(localQualifier), get(localQualifier)) }
    single<PluginWorkspaceApi> {
        val koin = getKoin()
        PluginWorkspaceApiImpl(
            workEnvs = get(localQualifier),
            workEnvFiles = get(localQualifier),
            automations = get(localQualifier),
            skills = get(localQualifier),
            sessionForks = get(localQualifier),
            sessions = get(localQualifier),
            triggerTask = { taskId, sid -> koin.get<ManualAutomation>(localQualifier).start(taskId, sid) },
        )
    }
    single<PluginConfigAndProviderApi> {
        val koin = getKoin()
        PluginConfigAndProviderApiImpl(
            userProfile = get(localQualifier),
            config = get(localQualifier),
            selection = get(localQualifier),
            usageStats = get(localQualifier),
            storageStats = get(localQualifier),
            jobCenter = get(localQualifier),
            providers = get(localQualifier),
            models = get(localQualifier),
            mcpServers = get(localQualifier),
            onMcpServerChanged = { id -> get<McpToolRegistry>(localQualifier).invalidate(id) },
            themeProvider = { platformBridge().getTheme() },
        )
    }
    single<PluginSystemApi> {
        val backupDir = File(filesDir(), "plugin-backups")
        val bridge = platformBridge()
        if (logcatReader != null) {
            PluginSystemApiImpl(
                backup = get(localQualifier),
                backupDir = backupDir,
                storageCleaner = get(localQualifier),
                networkLogs = get(localQualifier),
                platformBridge = bridge,
                logcatReader = logcatReader,
            )
        } else {
            PluginSystemApiImpl(
                backup = get(localQualifier),
                backupDir = backupDir,
                storageCleaner = get(localQualifier),
                networkLogs = get(localQualifier),
                platformBridge = bridge,
            )
        }
    }
    single<PluginHostApi> {
        val koin = getKoin()
        val fallbackModelProvider: () -> String? = {
            koin.get<SelectionStore>(localQualifier).startupSnapshot().modelId.ifBlank { null }
                ?: koin.get<ChatSelection>(localQualifier).currentModelId.value.ifBlank { null }
        }
        val llmAndTaskRunner = com.mine.mio.core.runtime.PluginLlmAndTaskRunner(
            models = get(localQualifier),
            providers = get(localQualifier),
            chatStream = get(localQualifier),
            fallbackModelId = fallbackModelProvider,
            toolCatalog = { koin.getOrNull(localQualifier) ?: koin.getOrNull() },
            toolDispatcher = { koin.getOrNull() },
        )
        PluginHostApiImpl(
            sessions = get(localQualifier),
            assistants = get(localQualifier),
            messages = get(localQualifier),
            models = get(localQualifier),
            runtime = get(),
            fallbackModelId = fallbackModelProvider,
            onRunSubmitted = { runId, sessionId, pluginId ->
                koin.get<PluginDaemonRunner>().registerPluginRun(runId, sessionId, pluginId)
            },
            onRunSubmitFailed = { runId, sessionId ->
                koin.get<PluginDaemonRunner>().unregisterPluginRun(runId, sessionId)
            },
            onSessionCreated = { sessionId, assistantId ->
                koin.get<PluginDaemonRunner>().notifySessionCreated(sessionId, assistantId)
            },
            onSessionUpdated = { sessionId, assistantId ->
                koin.get<PluginDaemonRunner>().notifySessionUpdated(sessionId, assistantId)
            },
            onSessionDeleted = { sessionId ->
                koin.get<PluginDaemonRunner>().notifySessionDeleted(sessionId)
            },
            deleteSessionCascade = { sessionId ->
                koin.get<SessionLifecycleCommands>(localQualifier).deleteSessions(listOf(sessionId))
            },
            deleteAssistantCascade = { assistantId ->
                koin.get<AssistantDeletion>().delete(assistantId)
            },
            extended = get(),
            media = get(),
            voice = get(),
            workspace = get(),
            configAndProviders = get(),
            system = get(),
            llmAndTaskRunner = llmAndTaskRunner,
            agentCommandsProvider = {
                koin.getOrNull<com.mine.mio.core.domain.session.AgentCommands>(localQualifier)
                    ?: koin.getOrNull<com.mine.mio.core.domain.session.AgentCommands>()
            },
            configs = get(localQualifier),
        )
    }
}
