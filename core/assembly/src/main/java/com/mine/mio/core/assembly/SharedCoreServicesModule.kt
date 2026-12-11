package com.mine.mio.core.assembly

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.assistant.AssistantCardImport
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.generation.SimpleImageGenerationService
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.observability.FlowTelemetrySource
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.tool.QuestionBus
import com.mine.mio.core.domain.tool.QuestionBusImpl
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.SessionTodoSource
import com.mine.mio.core.domain.tool.SubagentLiveBus
import com.mine.mio.core.domain.tool.TodoListStore
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.voice.SpeechService
import com.mine.mio.core.domain.workspace.LocalWorkspaceSourcesInspector
import com.mine.mio.core.domain.workspace.WorkspaceSourcesInspector
import com.mine.mio.core.knowledge.tool.knowledgeTools
import com.mine.mio.core.memory.tool.memoryTools
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.core.repository.SpeechSoundCacheImpl
import com.mine.mio.core.skill.tool.skillTools
import com.mine.mio.core.tools.di.buildSharedToolCatalog
import com.mine.mio.core.tools.local.ComfyAttachments
import com.mine.mio.core.workenv.git.WorkEnvWorktreeAdapter
import com.mine.mio.core.workenv.tool.WorkEnvToolContext
import com.mine.mio.core.workenv.tool.workenvTools
import java.io.File
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.scope.Scope
import org.koin.dsl.module

/**
 * 跨平台共享基础业务服务与工具目录装配（Android / Windows / Linux 唯一真相）：
 * 统一装配 `ChatSelection`、`TodoListStore`、`SubagentLiveBus`、`QuestionBus`、`SpeechService`、
 * 图像/卡片用例以及全套模块工具（`knowledge` / `workenv` / `memory` / `skill` + `buildSharedToolCatalog`）。
 * 宿主只需经 [platformTools] 传入平台差异工具组即可；Android 传入 [localQualifier] 隔离本机工具与远端路由。
 */
fun sharedCoreServicesAndToolsModule(
    filesDir: Scope.() -> File,
    cacheDir: Scope.() -> File,
    platformTools: Scope.(filesDir: File, uploadDir: File, cacheDir: File) -> List<Tool>,
    localQualifier: Qualifier? = null,
): Module = module {
    single { AssistantCardImport(get(), get()) }
    if (localQualifier != null) {
        single(localQualifier) {
            AssistantCardImport(get(localQualifier), get(localQualifier))
        }
    }
    single { ComfyAttachments(get(localQualifier), get(localQualifier)) }
    single { SimpleImageGenerationService(get(), get(), get()) }
    single { AdvancedImageGenerationService(get(), get()) }
    if (localQualifier != null) {
        single(localQualifier) {
            AdvancedImageGenerationService(get(localQualifier), get(localQualifier))
        }
    }
    single { ChatSelection(get(), get()) }
    if (localQualifier != null) {
        single(localQualifier) { ChatSelection(get(localQualifier), get(localQualifier)) }
    }
    single { TodoListStore(File(filesDir(), "todo"), get<MioCoreScopes>().ioScope) }
    bindDual<SessionTodoSource, TodoListStore>()
    single { SubagentLiveBus() }
    single { FlowTelemetryHub() }
    bindDual<FlowTelemetrySource, FlowTelemetryHub>()
    single<QuestionBus> {
        QuestionBusImpl { root -> get<SessionPermissions>(localQualifier).hasInteractionHost(root) }
    }
    single {
        SpeechService(
            tts = get(),
            asr = get(),
            cache = SpeechSoundCacheImpl(cacheDir()),
        )
    }
    single<WorkspaceSourcesInspector>(LOCAL_BACKEND_QUALIFIER) {
        LocalWorkspaceSourcesInspector(get(), getOrNull(), getOrNull(localQualifier))
    }
    single<WorkspaceSourcesInspector> { get<WorkspaceSourcesInspector>(LOCAL_BACKEND_QUALIFIER) }
    single<ToolCatalog>(LOCAL_BACKEND_QUALIFIER) {
        val fDir = filesDir()
        val cDir = cacheDir()
        val uploadDir = File(fDir, AttachmentRepository.UploadDirName)
        val moduleTools = knowledgeTools(
            get(localQualifier),
            get(localQualifier),
            get(localQualifier),
            get(localQualifier),
            get(localQualifier),
        ) +
            workenvTools(
                get(),
                get(localQualifier),
                get(localQualifier),
                get(localQualifier),
                get(),
                get(localQualifier),
                get(),
            ) +
            memoryTools(get(localQualifier), get(), get(localQualifier)) +
            skillTools(
                repo = get(localQualifier),
                project = get(),
                catalog = lazy { get<ToolCatalog>(localQualifier) },
                mcpServerRepo = get(localQualifier),
                revealRegistry = get(),
                admissions = get(),
            ) +
            platformTools(fDir, uploadDir, cDir)

        buildSharedToolCatalog(
            filesDir = fDir,
            uploadDir = uploadDir,
            worktrees = WorkEnvWorktreeAdapter(get()),
            workspaceRootFor = { sid ->
                runCatching {
                    val wc = WorkEnvToolContext(
                        get(),
                        get(localQualifier),
                        get(localQualifier),
                        get(localQualifier),
                    )
                    (wc.resolveRoot(sid) as? WorkEnvToolContext.Root.Ok)?.dir
                }.getOrNull()
            },
            extraTools = moduleTools,
            pluginTools = { get<PluginManager>().pluginTools() },
            localQualifier = localQualifier,
        )
    }
    single<ToolCatalog> { get<ToolCatalog>(LOCAL_BACKEND_QUALIFIER) }
}
