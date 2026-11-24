package com.mine.mio.di

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.automation.ManualAutomation
import com.mine.mio.core.domain.session.SessionLifecycleCommands
import com.mine.mio.core.domain.tool.PluginConfigAndProviderApi
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginHostExtendedApi
import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginRuntimeAdapter
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.core.domain.tool.PluginSystemApi
import com.mine.mio.core.domain.tool.PluginVoiceApi
import com.mine.mio.core.domain.tool.PluginWorkspaceApi
import com.mine.mio.core.plugin.PluginRuntimeBridge
import com.mine.mio.core.runtime.PluginConfigAndProviderApiImpl
import com.mine.mio.core.runtime.PluginDaemonRunner
import com.mine.mio.core.runtime.PluginHostApiImpl
import com.mine.mio.core.runtime.PluginHostExtendedApiImpl
import com.mine.mio.core.runtime.PluginMediaApiImpl
import com.mine.mio.core.runtime.PluginSystemApiImpl
import com.mine.mio.core.runtime.PluginVoiceApiImpl
import com.mine.mio.core.runtime.PluginWorkspaceApiImpl
import com.mine.mio.infra.MioDaemonService
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import java.io.File

// 插件宿主 API 与后台调度 Koin 装配模块（自 AgentRuntimeModule 拆出，集中管理全域 mio.* 端口装配）。
internal val pluginRuntimeModule = module {
    single<PluginRuntimeAdapter> { PluginRuntimeBridge(get(), get<RuntimeScope>().value) }
    single {
        val appContext = androidContext()
        PluginDaemonRunner(
            adapter = get(),
            runtime = get(),
            messages = get(),
            scope = get<RuntimeScope>().value,
            onActivePluginsChanged = { count -> MioDaemonService.sync(appContext, count) },
        )
    }
    single<PluginRuntimeStatusProvider> { get<PluginDaemonRunner>() }
    single<PluginHostExtendedApi> {
        val koin = getKoin()
        PluginHostExtendedApiImpl(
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
    single<PluginMediaApi> { PluginMediaApiImpl(get(), get()) }
    single<PluginVoiceApi> { PluginVoiceApiImpl(get(), get(), get()) }
    single<PluginWorkspaceApi> {
        val koin = getKoin()
        PluginWorkspaceApiImpl(
            workEnvs = get(),
            workEnvFiles = get(),
            flows = get(),
            flowExecutions = get(),
            automations = get(),
            skills = get(),
            sessionForks = get(),
            sessions = get(),
            triggerTask = { taskId, sid -> koin.get<ManualAutomation>().start(taskId, sid) },
        )
    }
    single<PluginConfigAndProviderApi> {
        PluginConfigAndProviderApiImpl(
            settings = get(),
            config = get(),
            selection = get(),
            usageStats = get(),
            storageStats = get(),
            jobCenter = get(),
            providers = get(),
            models = get(),
            mcpServers = get(),
            onMcpServerChanged = { id -> get<com.mine.mio.core.domain.tool.McpToolRegistry>().invalidate(id) },
        )
    }
    single<PluginSystemApi> {
        PluginSystemApiImpl(
            backup = get(),
            backupDir = File(androidContext().filesDir, "plugin-backups"),
            storageCleaner = get(),
            networkLogs = get(),
            systemPermissions = get(),
            mobileStatus = get(),
            petSettings = get(),
        )
    }
    single<PluginHostApi> {
        val koin = getKoin()
        PluginHostApiImpl(
            sessions = get(),
            assistants = get(),
            messages = get(),
            models = get(),
            runtime = get(),
            fallbackModelId = { koin.get<ChatSelection>().currentModelId.value.ifBlank { null } },
            onRunSubmitted = { runId, sessionId, pluginId ->
                koin.get<PluginDaemonRunner>().registerPluginRun(runId, sessionId, pluginId)
            },
            onRunSubmitFailed = { runId, sessionId ->
                koin.get<PluginDaemonRunner>().unregisterPluginRun(runId, sessionId)
            },
            onSessionDeleted = { sessionId ->
                koin.get<PluginDaemonRunner>().notifySessionDeleted(sessionId)
            },
            deleteSessionCascade = { sessionId ->
                koin.get<SessionLifecycleCommands>().deleteSessions(listOf(sessionId))
            },
            deleteAssistantCascade = { assistantId ->
                koin.get<com.mine.mio.core.domain.assistant.AssistantDeletion>().delete(assistantId)
            },
            extended = get(),
            media = get(),
            voice = get(),
            workspace = get(),
            configAndProviders = get(),
            system = get(),
        )
    }
}
