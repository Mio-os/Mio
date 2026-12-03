package com.mine.mio.core.tools.di

import com.mine.mio.core.domain.assistant.AssistantDeletion
import com.mine.mio.core.domain.tool.SubagentWorktreePort
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.tools.ToolCatalogImpl
import com.mine.mio.core.tools.local.AdvancedImageGenTool
import com.mine.mio.core.tools.local.AgentRunTool
import com.mine.mio.core.tools.local.AgentToolDeps
import com.mine.mio.core.tools.local.AskUserTool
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
import java.io.File
import org.koin.core.qualifier.Qualifier
import org.koin.core.scope.Scope

/**
 * 三端共享核心本地工具唯一装配口（Android :app 与 Linux/Windows :server 共用）。
 * 通用工具一律在此注册，确保新增核心工具在所有平台自动一致；
 * 各平台差异扩展工具（如 Android 的 browser/mobile/webGrab/google，或未来桌面端扩展）经 [extraTools] 注入。
 * [localQualifier] 非空时（Android 传入 `named("local_backend")`），所有工具依赖固定解析本机仓，杜绝远端串台。
 */
fun Scope.buildSharedToolCatalog(
    filesDir: File,
    uploadDir: File,
    readCacheDir: File? = null,
    worktrees: SubagentWorktreePort,
    workspaceRootFor: suspend (sessionId: String) -> File?,
    extraTools: List<Tool>,
    pluginTools: () -> List<Tool>,
    localQualifier: Qualifier? = null,
): ToolCatalog {
    val agentDeps = AgentToolDeps(
        models = get(localQualifier),
        providers = get(localQualifier),
        streams = get(localQualifier),
        selection = get(localQualifier),
        sessions = get(localQualifier),
        assistants = get(localQualifier),
        events = get(),
        live = get(),
        turns = get(),
        messageRepo = get(localQualifier),
        forks = get(localQualifier),
        worktrees = worktrees,
    )
    val localTools = buildList {
        addAll(moegirlTools(get()))
        addAll(
            appConfigTools(
                AppConfigDeps(
                    assistants = get(localQualifier),
                    sessions = get(localQualifier),
                    presets = get(localQualifier),
                    regexes = get(localQualifier),
                    regexGroups = get(localQualifier),
                    models = get(localQualifier),
                    config = get(localQualifier),
                    deleteAssistant = { id -> get<AssistantDeletion>().delete(id) },
                    cardImport = get(localQualifier),
                    selection = get(localQualifier),
                    providers = getOrNull(localQualifier),
                    knowledgeBases = getOrNull(localQualifier),
                    workEnvs = getOrNull(localQualifier),
                    mcpServers = getOrNull(localQualifier),
                    webSearchSettings = getOrNull(localQualifier),
                    voiceProfiles = getOrNull(localQualifier),
                    advancedImageProfiles = getOrNull(localQualifier),
                    videoProfiles = getOrNull(localQualifier),
                    userProfile = getOrNull(localQualifier),
                    toolDescriptions = getOrNull(localQualifier),
                    toolSettings = getOrNull(localQualifier),
                    automations = getOrNull(localQualifier),
                    pipelineRegistry = { getOrNull() },
                    toolCatalog = { getOrNull(localQualifier) },
                ),
            ),
        )
        addAll(hanimeTools(get(localQualifier), get()))
        addAll(vercelTools(get(localQualifier), get(localQualifier)))
        addAll(
            videoGenerationTools(
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                get(),
                get(),
            ),
        )
        add(
            AdvancedImageGenTool(
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                get(),
                get(),
            ),
        )
        add(ComfyImageQuery(get(localQualifier)))
        addAll(
            imageTools(
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                uploadDir,
                get(localQualifier),
                get(),
            ),
        )
        add(
            ReadImageTool(
                bases = listOf(filesDir, uploadDir),
                media = get(localQualifier),
                mediaCodec = get(),
                workspaceRootFor = workspaceRootFor,
            ),
        )
        add(AgentRunTool(agentDeps))
        addAll(agentControlTools(agentDeps))
        add(SessionSearchTool(get()))
        add(com.mine.mio.core.tools.local.ReadToolOutputTool(get()))
        getOrNull<com.mine.mio.core.domain.context.ContextViewStore>()?.let { views ->
            add(com.mine.mio.core.tools.local.context.ContextManageTool(get(localQualifier), views))
        }
        add(
            com.mine.mio.core.tools.local.context.ContextExportFileTool(
                messages = get(localQualifier),
                workEnvFiles = getOrNull(localQualifier),
                workspaceRootFor = workspaceRootFor,
            ),
        )
        addAll(backgroundJobTools(get(localQualifier)))
        add(AskUserTool(get()))
        add(
            PresentTool(
                basesFor = { sid ->
                    listOfNotNull(uploadDir, readCacheDir, workspaceRootFor(sid))
                },
            ),
        )
        addAll(goalTools(get()))
        add(TodoWriteTool(get(), get(localQualifier)))
        add(TodoReadTool(get(), get(localQualifier)))
        add(ScheduleCreateTool(get(localQualifier), get(localQualifier), get(localQualifier)))
        add(ScheduleListTool(get(localQualifier), get(localQualifier)))
        add(ScheduleUpdateTool(get(localQualifier), get(localQualifier), get(localQualifier)))
        add(ScheduleDeleteTool(get(localQualifier), get(localQualifier)))
        add(
            SearchToolsTool(
                catalog = lazy { get<ToolCatalog>(localQualifier) },
                mcpServerRepo = get(localQualifier),
                descriptionRepo = get(localQualifier),
                revealRegistry = get(),
                admissions = get(),
            ),
        )
        addAll(extraTools)
    }
    val webSearch = WebSearchTools(get(localQualifier), get(localQualifier))
    return ToolCatalogImpl(
        localTools = localTools,
        registry = get(localQualifier),
        mcpServerRepo = get(localQualifier),
        pluginTools = pluginTools,
        configuredTools = webSearch::registered,
        dynamicTools = getOrNull(),
    )
}
