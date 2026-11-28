package com.mine.mio.server

import com.mine.mio.core.domain.assistant.AssistantCardImport
import com.mine.mio.core.domain.assistant.AssistantDeletion
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.generation.SimpleImageGenerationService
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.knowledge.tool.knowledgeTools
import com.mine.mio.core.memory.tool.memoryTools
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.skill.tool.skillTools
import com.mine.mio.core.tools.ToolCatalogImpl
import com.mine.mio.core.tools.local.AdvancedImageGenTool
import com.mine.mio.core.tools.local.AgentRunTool
import com.mine.mio.core.tools.local.AgentToolDeps
import com.mine.mio.core.tools.local.AskUserTool
import com.mine.mio.core.tools.local.ComfyAttachments
import com.mine.mio.core.tools.local.ComfyImageQuery
import com.mine.mio.core.tools.local.PresentTool
import com.mine.mio.core.tools.local.ReadImageTool
import com.mine.mio.core.tools.local.ScheduleCreateTool
import com.mine.mio.core.tools.local.ScheduleDeleteTool
import com.mine.mio.core.tools.local.ScheduleListTool
import com.mine.mio.core.tools.local.ScheduleUpdateTool
import com.mine.mio.core.tools.local.SearchToolsTool
import com.mine.mio.core.tools.local.SessionSearchTool
import com.mine.mio.core.tools.local.TodoReadTool
import com.mine.mio.core.tools.local.TodoWriteTool
import com.mine.mio.core.tools.local.WebSearchTools
import com.mine.mio.core.tools.local.agentControlTools
import com.mine.mio.core.tools.local.appconfig.AppConfigDeps
import com.mine.mio.core.tools.local.appconfig.appConfigTools
import com.mine.mio.core.tools.local.backgroundJobTools
import com.mine.mio.core.tools.local.goalTools
import com.mine.mio.core.tools.local.hanimeTools
import com.mine.mio.core.tools.local.imageTools
import com.mine.mio.core.tools.local.moegirlTools
import com.mine.mio.core.tools.local.vercelTools
import com.mine.mio.core.tools.local.videoGenerationTools
import com.mine.mio.core.workenv.tool.WorkEnvToolContext
import com.mine.mio.core.workenv.tool.workenvTools
import java.io.File
import org.koin.core.module.Module
import org.koin.dsl.module

internal fun headlessToolCatalogModule(filesDir: File, cacheDir: File): Module = module {
    single { AssistantCardImport(get(), get(), get()) }
    single { ComfyAttachments(get(), get()) }
    single { SimpleImageGenerationService(get(), get(), get()) }
    single { AdvancedImageGenerationService(get(), get()) }
    single<ToolCatalog> {
        val uploadDir = File(filesDir, AttachmentRepository.UploadDirName)
        val readCacheDir = File(cacheDir, "read_image")
        val agentDeps = AgentToolDeps(
            models = get(),
            providers = get(),
            streams = get(),
            selection = get(),
            sessions = get(),
            assistants = get(),
            events = get(),
            live = get(),
            turns = get(),
            messageRepo = get(),
            forks = get(),
        )
        val localTools = mutableListOf<Tool>()
        localTools += moegirlTools(get()) +
            appConfigTools(
                AppConfigDeps(
                    assistants = get(),
                    sessions = get(),
                    presets = get(),
                    worldBooks = get(),
                    regexes = get(),
                    regexGroups = get(),
                    models = get(),
                    config = get(),
                    deleteAssistant = { id -> get<AssistantDeletion>().delete(id) },
                    cardImport = get(),
                    selection = get(),
                ),
            ) +
            hanimeTools(get(), get()) +
            vercelTools(get(), get()) +
            knowledgeTools(get(), get(), get(), get(), get()) +
            workenvTools(get(), get(), get(), get(), get()) +
            videoGenerationTools(get(), get(), get(), get(), get(), get()) +
            listOf(
                AdvancedImageGenTool(get(), get(), get(), get(), get(), get(), get(), get()),
                ComfyImageQuery(get()),
            ) +
            imageTools(get(), get(), get(), get(), get(), get(), uploadDir, get(), get()) +
            ReadImageTool(
                bases = listOf(filesDir, uploadDir),
                outDir = readCacheDir,
                media = get(),
                mediaCodec = get(),
            ) +
            memoryTools(get(), get(), get()) +
            skillTools(
                repo = get(),
                project = get(),
                catalog = lazy { get<ToolCatalog>() },
                mcpServerRepo = get(),
                revealRegistry = get(),
                admissions = get(),
            ) +
            AgentRunTool(agentDeps) +
            agentControlTools(agentDeps) +
            SessionSearchTool(get()) +
            backgroundJobTools(get()) +
            AskUserTool(get()) +
            PresentTool(
                basesFor = { sid ->
                    val workspace = runCatching {
                        val wc = WorkEnvToolContext(get(), get(), get(), get())
                        (wc.resolveRoot(sid) as? WorkEnvToolContext.Root.Ok)?.dir
                    }.getOrNull()
                    listOfNotNull(uploadDir, readCacheDir, workspace)
                },
            ) +
            goalTools(get()) +
            TodoWriteTool(get(), get()) +
            TodoReadTool(get(), get()) +
            ScheduleCreateTool(get(), get(), get()) +
            ScheduleListTool(get(), get()) +
            ScheduleUpdateTool(get(), get(), get()) +
            ScheduleDeleteTool(get(), get()) +
            SearchToolsTool(
                catalog = lazy { get<ToolCatalog>() },
                mcpServerRepo = get(),
                descriptionRepo = get(),
                revealRegistry = get(),
                admissions = get(),
            )
        val webSearch = WebSearchTools(get(), get())
        ToolCatalogImpl(
            localTools,
            get(),
            get(),
            pluginTools = { get<PluginManager>().pluginTools() },
            configuredTools = webSearch::registered,
        )
    }
}
