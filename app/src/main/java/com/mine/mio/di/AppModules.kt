package com.mine.mio.di

import com.mine.mio.core.automation.di.automationModule
import com.mine.mio.feature.automation.di.automationFeatureModule
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.tool.TodoListStore
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.browser.BrowserSession
import com.mine.mio.core.browser.browserTools
import com.mine.mio.core.knowledge.di.knowledgeModule
import com.mine.mio.core.knowledge.tool.knowledgeTools
import com.mine.mio.core.memory.di.memoryModule
import com.mine.mio.core.memory.tool.memoryTools
import com.mine.mio.core.mobile.di.mobileModule
import com.mine.mio.core.mobile.tool.mobileTools
import com.mine.mio.core.skill.SkillRepositoryImpl
import com.mine.mio.core.skill.tool.skillTools
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.tools.ToolCatalogImpl
import com.mine.mio.core.tools.android.toolAndroidModule
import com.mine.mio.core.tools.local.AgentRunTool
import com.mine.mio.core.tools.local.agentControlTools
import com.mine.mio.core.tools.local.appconfig.AppConfigDeps
import com.mine.mio.core.tools.local.appconfig.appConfigTools
import com.mine.mio.core.tools.local.goalTools
import com.mine.mio.core.tools.local.AgentToolDeps
import com.mine.mio.core.tools.local.TodoWriteTool
import com.mine.mio.core.tools.local.TodoReadTool
import com.mine.mio.core.tools.local.ScheduleCreateTool
import com.mine.mio.core.tools.local.ScheduleDeleteTool
import com.mine.mio.core.tools.local.ScheduleListTool
import com.mine.mio.core.tools.local.ScheduleUpdateTool
import com.mine.mio.core.tools.local.SearchToolsTool
import com.mine.mio.core.tools.local.AskUserTool
import com.mine.mio.core.tools.local.JobListTool
import com.mine.mio.core.tools.local.PresentTool
import com.mine.mio.core.tools.local.SessionSearchTool
import com.mine.mio.core.tools.local.google.googleTools
import com.mine.mio.core.tools.local.WebSearchTools
import com.mine.mio.core.tools.local.hanimeTools
import com.mine.mio.core.tools.local.vercelTools
import com.mine.mio.feature.creation.CreationLibraryViewModel
import com.mine.mio.feature.imagegen.AdvancedImageProfilesViewModel
import com.mine.mio.feature.creation.VideoCreationModel
import com.mine.mio.feature.videogen.VideoProfilesViewModel
import org.koin.core.module.dsl.viewModelOf
import com.mine.mio.core.tools.local.imageTools
import com.mine.mio.core.tools.local.moegirlTools
import com.mine.mio.core.tools.local.ReadImageTool
import com.mine.mio.core.tools.local.webgrab.webGrabTools
import com.mine.mio.core.workenv.android.workenvAndroidModule
import com.mine.mio.core.workenv.tool.workenvTools
import com.mine.mio.feature.assistant.di.assistantModule
import com.mine.mio.feature.chat.di.chatModule
import com.mine.mio.feature.datadetails.di.dataDetailsModule
import com.mine.mio.feature.datamanage.di.dataManageModule
import com.mine.mio.feature.home.di.homeModule
import com.mine.mio.feature.pets.di.petsModule
import com.mine.mio.feature.globalconfig.di.globalConfigModule
import com.mine.mio.feature.flow.di.flowFeatureModule
import com.mine.mio.feature.knowledge.di.knowledgeFeatureModule
import com.mine.mio.feature.logcat.di.logcatModule
import com.mine.mio.feature.memory.di.memoryFeatureModule
import com.mine.mio.feature.netcapture.di.netcaptureModule
import com.mine.mio.feature.preset.di.presetModule
import com.mine.mio.feature.provider.di.providerModule
import com.mine.mio.feature.regex.di.regexModule
import com.mine.mio.feature.settings.di.settingsModule
import com.mine.mio.feature.skill.di.skillFeatureModule
import com.mine.mio.feature.tools.di.toolsModule
import com.mine.mio.feature.userprofile.di.userProfileModule
import com.mine.mio.feature.voice.di.voiceModule
import com.mine.mio.feature.workenv.di.workenvFeatureModule
import com.mine.mio.feature.worldbook.di.worldBookModule
import com.mine.mio.infra.BootstrapService
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import com.mine.mio.core.plugin.PluginManager
import java.io.File
import kotlinx.coroutines.launch

val appModule = module {
    viewModelOf(::CreationLibraryViewModel)
    viewModelOf(::AdvancedImageProfilesViewModel)
    viewModelOf(::VideoCreationModel)
    viewModelOf(::VideoProfilesViewModel)
    single { com.mine.mio.core.tools.local.ComfyAttachments(get(),get()) }
    single { com.mine.mio.core.domain.generation.SimpleImageGenerationService(get(), get(), get()) }
    single { com.mine.mio.core.domain.generation.AdvancedImageGenerationService(get(), get()) }
    // 当前选中态（模型/助手/会话指针落 DataStore 持久）
    single { ChatSelection(get(), get()) }
    single {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        TodoListStore(File(androidContext().filesDir, "todo"), scope)
    }
    single<com.mine.mio.core.domain.tool.SessionTodoSource>(org.koin.core.qualifier.named("local_backend")) { get<TodoListStore>() }
    single<com.mine.mio.core.domain.tool.SessionTodoSource> { get<TodoListStore>() }
    // 子代理实时增量总线（只读页流式）
    single { com.mine.mio.core.domain.tool.SubagentLiveBus() }
    // 模型提问总线（#72 M4）：ask_user_question 挂起等拍板，UI 消费 AskUserDialog
    single<com.mine.mio.core.domain.tool.QuestionBus> { com.mine.mio.core.domain.tool.QuestionBusImpl { root -> get<com.mine.mio.core.domain.tool.SessionPermissions>().hasInteractionHost(root) } }
    // 语音合成编排（分段 → 逐段合成 → 缓存），cache 走 cacheDir/tts（派生数据，miss 即重新合成）
    single {
        com.mine.mio.core.domain.voice.SpeechService(
            tts = get(),
            asr = get(),
            cache = com.mine.mio.core.repository.SpeechSoundCacheImpl(androidContext().cacheDir),
        )
    }
    // 启动引导：首次播种内置服务商/助手/默认预设/系统任务 + 恢复上次选中 + Rounds 冷启补评（幂等）
    single {
        val koin = getKoin()
        BootstrapService(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(),
            startBackgroundDelivery = { koin.get<com.mine.mio.core.runtime.RuntimeBackgroundDelivery>() })
    }
    // 工具目录装配：本地全套工具（萌百/Hanime1/网页抓取/RAG/工作环境/生图/记忆/子代理/任务清单等），
    // 两处 get() 共用 core:network 的共享 OkHttpClient。本地工具页的显示顺序由 feature:tools 的 LocalToolSection 定义。
    single { BrowserSession() }
    single<ToolCatalog> {
        val localTools = mutableListOf<Tool>()
        val agentDeps = AgentToolDeps(
            models = get(),
            providers = get(),
            streams = get(),
            selection = get(),
            sessions = get(),
            assistants = get(),
            events = get(),
            live = get(),
            // 子代理生成与主聊天同一条管线
            turns = get(),
            // fork_parent 的父会话背景快照源
            messageRepo = get(),
            // fork_parent 真 fork：父会话窗口按消息树结构拷进子会话
            forks = get(),
        )
        localTools += moegirlTools(get()) +
            // 配置管理（appconfig）：AI 改助手/预设/世界书/正则——全部直调 domain 仓库写口，
            // 与 UI 的 ViewModel 是同一个函数（零中间文件、零导入导出）；组默认关。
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
                    // 删除能力端口：装配点接 domain 用例（与 UI 三点菜单同一个 AssistantDeletion）
                    deleteAssistant = { id -> get<com.mine.mio.core.domain.assistant.AssistantDeletion>().delete(id) },
                    cardImport = get(),
                    selection = get(),
                ),
            ) +
            // 谷歌四件（search/news/images/lens）：无 key 直抓谷歌，复用 WebGrab 引擎与共享串行闸；
            // bases 与 read_image 同款（filesDir + 上传目录），Lens 本地图按此解析
            googleTools(
                androidContext(),
                bases = listOf(androidContext().filesDir, File(androidContext().filesDir, AttachmentRepository.UploadDirName)),
            ) +
            hanimeTools(get(), get()) + vercelTools(get(), get()) + webGrabTools(androidContext()) + browserTools(get(), androidContext()) +
            knowledgeTools(get(), get(), get(), get(), get()) +
            workenvTools(get(), get(), get(), get(), get()) +
            com.mine.mio.core.tools.local.videoGenerationTools(get(), get(), get(), get(), get(), get()) +
            listOf(com.mine.mio.core.tools.local.AdvancedImageGenTool(get(), get(), get(), get(), get(), get(), get(), get()),
                com.mine.mio.core.tools.local.ComfyImageQuery(get())) +
            imageTools(get(), get(), get(), get(), get(), get(), File(androidContext().filesDir, AttachmentRepository.UploadDirName), get(), get()) +
            // 视觉通道：read_image（相对路径按文件目录 + 上传目录解析；降采样产物落 cache）
            ReadImageTool(
                bases = listOf(androidContext().filesDir, File(androidContext().filesDir, AttachmentRepository.UploadDirName)),
                outDir = File(androidContext().cacheDir, "read_image"),
                media = get(),
                mediaCodec = get(),
            ) +
            memoryTools(get(), get(), get()) +
            // 技能两件套（#72 M6 D8）：skill_list 编目 + skill 全文回传（支持 allowed-tools 按策略揭示）；附属文件走 workenv skills/ 根
            skillTools(
                repo = get(),
                project = get(),
                catalog = lazy { get<ToolCatalog>() },
                mcpServerRepo = get(),
                revealRegistry = get(),
                admissions = get(),
            ) +
            // Mobile use 二十件（#82 M1+M2+M3）：无障碍通道 + 视觉通道 + ADB 通道（截图经 cacheDir 落盘回传模型；
            // 手势被拦截时 ADB input 兜底；adb_shell 危险模式走审批卡）
            mobileTools(get(), get(), get(), File(androidContext().cacheDir, "mobile_screenshot")) +
            AgentRunTool(agentDeps) +
            // 子代理控制面：列 / 续话 / 停止（#72 M2）
            agentControlTools(agentDeps) +
            // 会话检索：消息全文 + 事件日志（#72 M3）
            SessionSearchTool(get()) +
            // 后台作业统一三件套（job_list / job_output / job_cancel）：绑统一聚合中心
            com.mine.mio.core.tools.local.backgroundJobTools(get()) +
            // 交互与交付：提问卡（挂起等用户拍板）+ 交付卡（#72 M4）
            AskUserTool(get()) +
            PresentTool(
                basesFor = { sid ->
                    // 相对路径解析基：上传目录 + read_image 缓存 + 工作区根（按会话绑定解析）
                    val upload = File(androidContext().filesDir, AttachmentRepository.UploadDirName)
                    val readCache = File(androidContext().cacheDir, "read_image")
                    val workspace = runCatching {
                        val wc = com.mine.mio.core.workenv.tool.WorkEnvToolContext(get(), get(), get(), get())
                        (wc.resolveRoot(sid) as? com.mine.mio.core.workenv.tool.WorkEnvToolContext.Root.Ok)?.dir
                    }.getOrNull()
                    listOfNotNull(upload, readCache, workspace)
                },
            ) +
            goalTools(get()) +
            TodoWriteTool(get(), get()) + TodoReadTool(get(), get()) +
            ScheduleCreateTool(get(), get(), get()) + ScheduleListTool(get(), get()) +
            ScheduleUpdateTool(get(), get(), get()) + ScheduleDeleteTool(get(), get()) +
            // 工具揭示：命中记入会话激活集（下一轮声明进 tools 才可调）；catalog 走 Lazy 破装配自引用
            SearchToolsTool(
                catalog = lazy { get<ToolCatalog>() },
                mcpServerRepo = get(),
                descriptionRepo = get(),
                revealRegistry = get(),
                admissions = get(),
            )
        val webSearch = WebSearchTools(get(), get())
        ToolCatalogImpl(
            localTools, get(), get(),
            pluginTools = { get<PluginManager>().pluginTools() },
            configuredTools = webSearch::registered,
        )
    }
    // 插件引擎与管理器：Jetpack JavaScriptEngine 跨进程 V8 沙箱 + filesDir/plugins 文件系统即真相；
    // 工具面经 ToolCatalog 的 pluginTools 源并入；devEnvsRoot 供「从工作环境安装」扫描 AI 写好的插件目录。
    single<com.mine.mio.core.plugin.PluginJsEngine> {
        com.mine.mio.core.plugin.AndroidJsSandboxEngine(androidContext())
    }
    single {
        val koin = getKoin()
        PluginManager(
            pluginsDir = File(androidContext().filesDir, "plugins"),
            devEnvsRoot = File(androidContext().filesDir, "workenv/envs"),
            httpClient = com.mine.mio.infra.OkHttpPluginHttpClient(get()),
            hostApiProvider = { koin.get<com.mine.mio.core.domain.tool.PluginHostApi>() },
            webSocketClient = com.mine.mio.infra.OkHttpPluginWebSocketClient(get()),
            jsEngine = get(),
        )
    }
    single<com.mine.mio.core.plugin.PluginStore> { get<PluginManager>() }
    // 技能仓库：filesDir/skills 文件系统即真相 + 已启用插件随包 skills/ 动态挂载（停用/卸载自动下架）
    single {
        SkillRepositoryImpl(
            skillsDir = File(androidContext().filesDir, "skills"),
            bundledRoots = {
                get<PluginManager>().enabledSkillDirs().map {
                    com.mine.mio.core.skill.BundledSkillRoot(
                        namespace = "plugin:${it.pluginId}",
                        label = "插件「${it.pluginName}」",
                        dir = it.skillsDir,
                    )
                }
            },
        )
    }
    single<SkillRepository> { get<SkillRepositoryImpl>() }
    single<com.mine.mio.core.domain.workspace.WorkspaceSkillSource> {
        com.mine.mio.core.skill.ProjectSkills()
    }
    // 各 feature 的 ViewModel 装配（路由与 ViewModel 驻留各自 feature 模块，app 壳只做汇聚）
    includes(
        chatModule, settingsModule, providerModule, assistantModule, dataDetailsModule, dataManageModule,
        toolAndroidModule, knowledgeModule, workenvAndroidModule, memoryModule, mobileModule, toolsModule, netcaptureModule, logcatModule,
        presetModule, worldBookModule, regexModule, userProfileModule, knowledgeFeatureModule,
        workenvFeatureModule, memoryFeatureModule, homeModule, petsModule, dataBackupAndroidModule,
        globalConfigModule,
        voiceModule,
        flowFeatureModule,
        automationModule,
        agentRuntimeModule,
        pluginRuntimeModule,
        automationFeatureModule,
        skillFeatureModule,
    )
}
