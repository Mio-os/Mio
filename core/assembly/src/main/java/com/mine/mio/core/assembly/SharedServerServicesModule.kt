package com.mine.mio.core.assembly

import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.asUserProfileRepository
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.workspace.LocalWorkspaceSourcesInspector
import com.mine.mio.core.server.MioServerServices
import java.io.File
import org.koin.core.module.Module
import org.koin.core.scope.Scope
import org.koin.dsl.module

/**
 * 跨平台 `MioServerServices` 唯一装配入口：
 * 供无头 `:server`（Windows / Linux）以及 Android 独立 `:server` 进程直接复用，
 * 任意节点只需装载此模块即可经 `MioHttpServer` 对外暴露全套 `/api/v1` 服务。
 */
fun sharedServerServicesModule(
    userProfileAvatarDir: (Scope.() -> File)? = null,
): Module = module {
    single {
        val koin = getKoin()
        val settings = get<SettingsRepository>()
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
            manualAutomation = get(),
            automationDeliveries = get(),
            media = get(),
            usageStats = get(),
            storageStats = get(),
            remoteModels = get(),
            chatStream = get(),
            linuxEnv = get(),
            dataBackup = get(),
            storageCleaner = get(),
            attachments = get(),
            nodeFiles = get(),
            webSearchSettings = get(),
            webSearch = get(),
            networkLogs = get(),
            sessionLogs = get(),
            plugins = get(),
            pluginRuntimeStatus = get(),
            existingToolNames = { koin.get<ToolCatalog>().all().map { it.definition.name }.toSet() },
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
            backgroundJobs = get(),
            userProfile = settings.asUserProfileRepository(),
            userProfileAvatarDir = userProfileAvatarDir?.invoke(this),
            toolCatalog = get(),
            vercelGateway = get(),
            mcpToolRegistry = get(),
            mcpOAuth = get(),
            permissionEnvironments = get(),
            workspaceSources = getOrNull() ?: LocalWorkspaceSourcesInspector(get(), getOrNull(), getOrNull()),
        )
    }
}
