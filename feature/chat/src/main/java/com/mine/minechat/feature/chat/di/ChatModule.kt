package com.mine.minechat.feature.chat.di

import android.content.Context
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.session.JsonlSessionLog
import com.mine.minechat.core.session.JsonlSessionRecorder
import com.mine.minechat.core.session.PromptSnapshotStore
import com.mine.minechat.core.session.SessionRecorder
import com.mine.minechat.feature.chat.ChatDisplayScripts
import com.mine.minechat.feature.chat.ChatDrawerViewModel
import com.mine.minechat.feature.chat.ChatGenerationHost
import com.mine.minechat.feature.chat.ChatScopedHostFactory
import com.mine.minechat.feature.chat.ChatSessionNavigator
import com.mine.minechat.feature.chat.HeadlessTurnRunner
import com.mine.minechat.feature.chat.ChatViewModel
import com.mine.minechat.feature.chat.A2uiActionBus
import com.mine.minechat.feature.chat.AgentEventWiring
import com.mine.minechat.feature.chat.AutomationDeliverWiring
import com.mine.minechat.feature.chat.SessionDeletion
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.DisplayRegexSlowListStore
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.minechat.feature.chat.message.parts.richtext.FinalMarkdownDiskStore
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import com.mine.minechat.feature.chat.background.BackgroundCenterViewModel
import com.mine.minechat.feature.chat.composer.SessionConfigViewModel
import com.mine.minechat.feature.chat.notify.AppForegroundTracker
import com.mine.minechat.feature.chat.viewstate.ChatViewStateStore
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

val chatModule = module {
    single<com.mine.minechat.core.domain.workspace.WorkspaceRebinder> {
        com.mine.minechat.feature.chat.ChatWorkspaceRebinder(get(), get(), get(), get(), get())
    }
    single { com.mine.minechat.feature.chat.FlowTaskLive() }
    // 会话任务解析口（T9.1，服务化方案）：会话 + 助手统一解析；执行体/程序化轮/子代理共用。
    single<com.mine.minechat.core.domain.session.SessionTaskResolver> {
        com.mine.minechat.core.agent.orchestrate.SessionTaskResolverImpl(get(), get())
    }
    // 上下文压缩决策口（T9.2，服务化方案）：判定 + 执行在 core:agent/orchestrate；引擎 = ContextCompressor。
    single<com.mine.minechat.core.domain.session.ContextBudget> {
        val engine = com.mine.minechat.core.domain.task.ContextCompressor(get(), get(), get())
        com.mine.minechat.core.agent.orchestrate.ContextBudgetImpl(get(), get(), get(), get(), engine::compress)
    }
    // ST 组装管线接线面：各仓库 → PromptBuilder；Settings/Model 仓储供宏接线，Memory 仓储供记忆注入六宏，
    // Skill 仓储供 {{skill}} 技能目录宏（#72 M6 L1，只承载描述）。
    single {
        ChatPromptAssembler(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get())
    }
    // 会话事件日志：写口 filesDir/session-log 单写者顺序落盘，prompt 快照内容寻址；写失败静默不影响生成。
    single<SessionRecorder> {
        val context: Context = get()
        val root = File(context.filesDir, "session-log")
        JsonlSessionRecorder(
            sink = JsonlSessionLog(root, CoroutineScope(SupervisorJob() + Dispatchers.IO)),
            snapshots = PromptSnapshotStore(root),
        )
    }
    // GoalAccess：工具 goal_set/goal_complete 与收口续跑共用（T9.4：内核是 app 单例，goalFor 不依赖执行体接线）。
    single<com.mine.minechat.core.domain.tool.GoalAccess> {
        object : com.mine.minechat.core.domain.tool.GoalAccess {
            private fun access(sessionId: String) = get<com.mine.minechat.core.kernel.AgentKernel>().goalFor(sessionId)
            override fun get(sessionId: String) = access(sessionId).get(sessionId)
            override fun set(sessionId: String, goal: com.mine.minechat.core.model.Goal?) = access(sessionId).set(sessionId, goal)
            override fun compareAndSet(sessionId: String, expected: com.mine.minechat.core.model.Goal, updated: com.mine.minechat.core.model.Goal) =
                access(sessionId).compareAndSet(sessionId, expected, updated)
        }
    }
    // 内核 UI 缝接线钩（#81 T9.4 D2）：外部面（AppFunctions/ADB/提交方）经 ensureWired() 取内核——
    // 拉起主宿主完成 executor + 会话生命周期接线后返回，冷调可用性与旧形态（get 即拉宿主）逐字一致。
    single<com.mine.minechat.core.kernel.KernelUiWiring> {
        com.mine.minechat.core.kernel.KernelUiWiring { get<ChatGenerationHost>().turnKernel }
    }
    // 子代理回合管线（#81 T9.3 SubagentPipeline，core:agent/orchestrate）：resolve→generate→persist 与结算；
    // ToolCatalog/Dispatcher 用 lazy 断开构造环。
    single {
        val koin = getKoin()
        com.mine.minechat.core.agent.orchestrate.SubagentTurnRunner(
            modelRepo = get(),
            providerRepo = get(),
            chatStreamRepo = get(),
            toolCatalog = lazy { koin.get() },
            toolDispatcher = lazy { koin.get() },
            toolDescriptionRepo = get(),
            mcpServerRepo = get(),
            revealRegistry = get(),
            promptAssembler = get(),
            messageRepo = get(),
            sessionRepo = get(),
            resolver = get(),
            settingsRepo = get(),
            postReceipt = get<com.mine.minechat.core.kernel.AgentKernel>()::postSubagentReceipt,
            recorder = get(),
        )
    }
    // 任意会话一轮生成：实现住本模块，core:tools 只认 domain 接口。
    single {
        HeadlessTurnRunner(
            // 提交方（start → kernel.submit）：经接线钩取内核——拉起主宿主完成执行体接线（与旧形态一致）
            kernel = get<com.mine.minechat.core.kernel.KernelUiWiring>().ensureWired(),
        )
    }
    // domain 接口别名（core:tools 消费面）：转发到上面的具体型注册
    single<SessionTurnService> { get<HeadlessTurnRunner>() }
    // 显示端正则脚本流：四路 Room Flow → 渲染端换肤；SIMPLE 下预设内置脚本不收集，模式为唯一权威。
    single { ChatDisplayScripts(get(), get(), get(), get(), get()) }
    // 生成宿主：生命周期随进程不随页面，生成跑在宿主自己的 scope 上，切页/切会话/退后台都不中断。
    // 六件套 + automationEvents 必须 Lazy：宿主在首帧（VM 创建）就被求值，改非惰性会把重活拉回冷启动首帧。
    single {
        val koin = getKoin()
        ChatGenerationHost(
            application = get(),
            foreground = get(),
            viewState = get(),
            selection = get(),
            modelRepo = get(),
            assistantRepo = get(),
            sessionRepo = get(),
            taskResolver = get(),
            contextBudget = get(),
            turnKernel = get(),
            postSubagentReceipt = get<com.mine.minechat.core.kernel.AgentKernel>()::postSubagentReceipt,
            messageRepo = get(),
            settingsRepo = get(),
            skinSnapshots = get(),
            richPreheat = get(),
            finalMarkdown = get(),
            providerRepo = lazy { koin.get() },
            chatStreamRepo = lazy { koin.get() },
            toolCatalog = lazy { koin.get() },
            toolDispatcher = lazy { koin.get() },
            toolDescriptionRepo = lazy { koin.get() },
            mcpServerRepo = lazy { koin.get() },
            revealRegistry = lazy { koin.get() },
            promptAssembler = lazy { koin.get() },
            automationEvents = lazy { koin.get() },
            roundAutomation = lazy { koin.get() },
            sessionRecorder = lazy { koin.get() },
            hooks = get(),
        )
    }
    // 子代理页的会话作用域宿主工厂：主聊天宿主仍是进程单例，只在子代理入口按会话建一份。
    single { ChatScopedHostFactory(getKoin()) }
    // 删除会话唯一用例：取消生成 → 事务删主库子树/config → 清附属存储（memory/todo/schedule/skin）→ 内存清场。
    // 自带进程级 scope（删除必须比抽屉活得久）；单删/多选删都走这里。
    single { SessionDeletion(get(), get(), get(), get(), get(), get(), get(), get()) }
    // 前后台判定（生成通知）：随宿主在首帧求值创建，之后由 Activity 生命周期回调纠正。
    single { AppForegroundTracker(get()) }
    // 视图状态落盘口：chat_view_state SP 是权威源本身，本模块自持；single 使宿主与抽屉 VM 共用同一实例一处收口。
    single { ChatViewStateStore(get()) }
    // 深链回跳落点（通知点击 → minechat://chat/{sid}）：无状态、随取随用
    single { ChatSessionNavigator(get(), get()) }
    // 显示换肤快照仓：cacheDir/display_cache 每会话一文件的可再生缓存（丢了退回现算，不进备份/导出）。
    // 工厂内顺带把慢名单 SP 仓装进 DisplayRegexTransformer，冷进程开局即跳过病态脚本；宿主与 ChatScreen 共用。
    single {
        val context: Context = get()
        DisplayRegexTransformer.installSlowScriptStore(DisplayRegexSlowListStore(context))
        DisplaySkinSnapshotStore(File(context.cacheDir, "display_cache"))
    }
    // 富内容进程宿主：全局唯一 WebView（惰性首任务建）+ 协调器 + 快照仓 + 激活态；开关默认关，零冷启动成本。
    // T12 公用桥挂载面：命令集注册制扩展，当前空置。
    single { RichContentHost(get()) }
    // 富内容装载期预恢复：磁盘快照态先于组合回填协调器 + 视口位图预解码；开关全关时读一次偏好即退出。
    single { RichContentPreheat(get(), get()) }
    single { FinalMarkdownDiskStore(File(get<Context>().cacheDir, "final_markdown")) }
    single { FinalMarkdownCache(get()) }
    // speech 传 Lazy：VM 构造不再解析 SpeechService（它摸 cacheDir + DataStore）
    viewModel { com.mine.minechat.feature.chat.composer.ChatPermissionsViewModel(get()) }
    viewModel { ChatViewModel(get(), speech = lazy { get() }, profiles = get()) }
    viewModelOf(::ChatDrawerViewModel)
    // 后台中心 VM：右上角入口三分区（子代理/后台作业/沉淀）三源合一
    viewModelOf(::BackgroundCenterViewModel)
    // 提示词注入模式 sheet VM：当前会话的覆盖值流 + 就地写库；tile 值与 sheet 共用同一实例
    // 执行模式页 VM：runMode/flowId 读·写分流（同注入页口径）
    viewModelOf(::SessionConfigViewModel)
    // 自动化 Deliver 轨：编排器发投递请求 → 内核（source=SCHEDULE 同款通道）
    // 不 createdAtStart：由 ChatWiring 在首个聊天页进场时求值，避免 startKoin 期把整张图拉上主线程。
    single<AutomationDeliverWiring> {
        val host = get<ChatGenerationHost>()
        AutomationDeliverWiring(get(), host.programmaticTurns, host.sessions::reload)
    }
    // 事件喂回 v2：收 AgentEventBus → 2s 合并 → 内核 submit(source=JOB|SUBAGENT)
    single<AgentEventWiring> { AgentEventWiring(get(), get<ChatGenerationHost>().programmaticTurns, get()) }
    // A2UI 卡片交互总线（M2）：A2uiCardHost 拦截器投递 → ChatScreen 挂载点消费成程序化一轮（EXTERNAL）
    single { A2uiActionBus() }
    // A2UI 宿主寄存表（M2.1 修复：宿主出组合域，messageId→host 访问序 LRU 32——出屏不销毁、回屏复用）
    single { com.mine.minechat.feature.chat.message.parts.A2uiCardHostRegistry() }
}
