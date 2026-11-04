package com.mine.minechat.di

import com.mine.minechat.core.backup.di.dataBackupModule
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.knowledge.di.knowledgeModule
import com.mine.minechat.core.knowledge.tool.knowledgeTools
import com.mine.minechat.core.memory.di.memoryModule
import com.mine.minechat.core.memory.tool.memoryTools
import com.mine.minechat.core.tools.ToolCatalogImpl
import com.mine.minechat.core.tools.di.toolModule
import com.mine.minechat.core.tools.local.AgentRunTool
import com.mine.minechat.core.tools.local.goalTools
import com.mine.minechat.core.tools.local.AgentToolDeps
import com.mine.minechat.core.tools.local.TodoWriteTool
import com.mine.minechat.core.tools.local.ScheduleCreateTool
import com.mine.minechat.core.tools.local.ScheduleDeleteTool
import com.mine.minechat.core.tools.local.ScheduleListTool
import com.mine.minechat.core.tools.local.ScheduleUpdateTool
import com.mine.minechat.core.tools.local.SearchToolsTool
import com.mine.minechat.core.tools.local.hanimeTools
import com.mine.minechat.core.tools.local.imageTools
import com.mine.minechat.core.tools.local.moegirlTools
import com.mine.minechat.core.tools.local.webgrab.webGrabTools
import com.mine.minechat.core.workenv.di.workenvModule
import com.mine.minechat.core.workenv.tool.workenvTools
import com.mine.minechat.feature.assistant.di.assistantModule
import com.mine.minechat.feature.chat.di.chatModule
import com.mine.minechat.feature.datadetails.di.dataDetailsModule
import com.mine.minechat.feature.datamanage.di.dataManageModule
import com.mine.minechat.feature.home.di.homeModule
import com.mine.minechat.feature.globalconfig.di.globalConfigModule
import com.mine.minechat.feature.flow.di.flowFeatureModule
import com.mine.minechat.feature.knowledge.di.knowledgeFeatureModule
import com.mine.minechat.feature.logcat.di.logcatModule
import com.mine.minechat.feature.memory.di.memoryFeatureModule
import com.mine.minechat.feature.netcapture.di.netcaptureModule
import com.mine.minechat.feature.preset.di.presetModule
import com.mine.minechat.feature.provider.di.providerModule
import com.mine.minechat.feature.regex.di.regexModule
import com.mine.minechat.feature.settings.di.settingsModule
import com.mine.minechat.feature.tools.di.toolsModule
import com.mine.minechat.feature.userprofile.di.userProfileModule
import com.mine.minechat.feature.voice.di.voiceModule
import com.mine.minechat.feature.workenv.di.workenvFeatureModule
import com.mine.minechat.feature.worldbook.di.worldBookModule
import com.mine.minechat.infra.BootstrapService
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import java.io.File

val appModule = module {
    // 当前选中态（模型/助手/会话指针落 DataStore 持久；列表数据走仓库；
    // 第二参 SessionRepository 供「切助手恢复该助手上次会话」的归属校验，）
    single { ChatSelection(get(), get()) }
    // 任务清单内存态（T2）：会话级清单流，零持久化（进程死即失）；写入方 = todo_write，读取方 = 聊天页进度卡
    single { TodoListStore(File(androidContext().filesDir, "todo")) }
    // 后台事件总线（T6 事件喂回）：后台作业/子代理收尾 → 消费方以显式用户消息喂回会话
    single { com.mine.minechat.core.domain.tool.AgentEventBus() }
    // 子代理实时增量总线（只读页流式）
    single { com.mine.minechat.core.domain.tool.SubagentLiveBus() }
    // 语音合成编排（分段 → 逐段合成 → 缓存）：逻辑处理整条链的入口。
    // 消费面 = 任何想「把一段文本变成音频」的地方（M1 暂无 UI 调用方，供外部按需注入）。
    // cache 走 cacheDir/tts（派生数据，系统可清，miss 即重新合成）。
    single {
        com.mine.minechat.core.domain.voice.SpeechService(
            tts = get(),
            asr = get(),
            cache = com.mine.minechat.core.repository.SpeechSoundCacheImpl(androidContext().cacheDir),
        )
    }
    // 首次启动播种内置服务商/助手/内置默认预设（BUILTIN_PRESET_ID，PRESET 模式兜底与对拍基准）
    // + 恢复上次选中模型/助手/会话（会话恢复受设置「启动时回到原会话」门控；幂等）
    // + 记忆沉淀启动补漏（M1，15s 宽限后 7 天窗口回灌，方案 D5 触发⑤）
    single { BootstrapService(get(), get(), get(), get(), get(), get(), get(), get()) }
    // 工具目录装配（自 core:tools 上移，§2.1 app = DI 装配层）：本地工具 = 萌百 + Hanime1 + 网页抓取 + 知识库 RAG + 工作环境（文件八件 + shell + 后台四件）+ 图片生成 + 记忆六组汇合 + 子代理派发 + 任务清单
    // （列表顺序即 UI 分区排序：搜索分区萌娘百科在上、Hanime1 次之、网页抓取在末；知识/工作环境/生图/记忆/子代理/任务清单分区按组 id 分流）
    // 两处 `get()` 是同一个**共享 OkHttpClient**（core:network 注册）：两组爬虫工具由此共用全应用那一个连接池
    // ——core:tools 与 core:network 无编译期依赖，故按类型传客户端而不是传 HttpClients（性能债务 #5）。
    // workenvTools 第四参 = ToolApprovalGate（workenvModule 单例，shell 工具审批挂起点；UI 弹窗 T17 消费同一实例）。
    // imageTools 末参 = 生图落盘目录 filesDir/upload（附件真相目录，D7；RepositoryModule 的 AttachmentRepositoryImpl 同款取法）。
    // memoryTools = 记忆四件（read/write/edit/delete，3 级×2 栏模型；零隐式注入，勾组即开关）。
    // AgentRunTool = 子代理派发：
    // 子会话 = 主库真会话（parentSessionId 标记），turns = 统一生成服务（主聊天同一条管线）；
    // 当前过滤 agent 组、无嵌套/深度闸；续聊只由用户在子代理页手动发起。
    // TodoWriteTool = 任务清单（todo 组，工具异步 T2）：清单本体 = TodoListStore（内存态 + 可选落盘 filesDir/todo），UI 进度卡同源。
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
            // 子代理生成 = 主聊天同一条管线（SessionTurnService 实现住 feature:chat）
            turns = get(),
        )
        localTools += moegirlTools(get()) + hanimeTools(get(), get()) + webGrabTools(androidContext()) +
            knowledgeTools(get(), get(), get(), get(), get()) +
            workenvTools(get(), get(), get(), get()) +
            imageTools(get(), get(), get(), get(), get(), get(), File(androidContext().filesDir, AttachmentRepository.UploadDirName)) +
            memoryTools(get(), get()) +
            AgentRunTool(agentDeps) +
            goalTools(get()) +
            TodoWriteTool(get(), get()) +
            ScheduleCreateTool(get(), get()) + ScheduleListTool(get(), get()) +
            ScheduleUpdateTool(get(), get()) + ScheduleDeleteTool(get(), get()) +
            // #67 揭示通道：搜池子返回 schema 并把命中记入会话激活集（激活制——下一轮声明进 tools
            // 才可调）。catalog 走 Lazy 破装配自引用（本 single 正在构造 ToolCatalog，延迟到首查才取）。
            SearchToolsTool(
                catalog = lazy { get<ToolCatalog>() },
                mcpServerRepo = get(),
                descriptionRepo = get(),
                revealRegistry = get(),
            )
        ToolCatalogImpl(localTools, get(), get())
    }
    // 各 feature 的 ViewModel 装配（路由与 ViewModel 驻留各自 feature 模块，app 壳只做汇聚）
    includes(
        chatModule, settingsModule, providerModule, assistantModule, dataDetailsModule, dataManageModule,
        toolModule, knowledgeModule, workenvModule, memoryModule, toolsModule, netcaptureModule, logcatModule,
        presetModule, worldBookModule, regexModule, userProfileModule, knowledgeFeatureModule,
        workenvFeatureModule, memoryFeatureModule, homeModule, dataBackupModule,
        globalConfigModule,
        voiceModule,
        flowFeatureModule,
    )
}
