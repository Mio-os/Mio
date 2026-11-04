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
import com.mine.minechat.feature.chat.AgentEventWiring
import com.mine.minechat.feature.chat.AgentFeedHub
import com.mine.minechat.feature.chat.ScheduleRuntime
import com.mine.minechat.feature.chat.ScheduleWiring
import com.mine.minechat.feature.chat.SessionDeletion
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.minechat.feature.chat.message.DisplayRegexSlowListStore
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import com.mine.minechat.feature.chat.composer.PromptModeViewModel
import com.mine.minechat.feature.chat.composer.RunModeViewModel
import com.mine.minechat.feature.chat.composer.SubagentViewModel
import com.mine.minechat.feature.chat.composer.TodoViewModel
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
    // ST 组装管线接线面（PresetRepository/WorldBookRepository/RegexRepository/SettingsRepository/ModelRepository → PromptBuilder；
    // SettingsRepository 供 {{user}}/{{persona}} 宏接线读用户档案，ModelRepository 供编辑落库烘焙解析 {{model}} 显示名；
    // MemoryRepository 供记忆注入六宏（{{memory_*}}/{{profile_*}}）在 suspend 侧查库拼池 → 经 dynamicMacros 注入宏引擎）
    // 生成中插话两层入口的接线面（steer=步内 / followUp=回合后）：宿主与发送协调器共用同一份登记表
    single { AgentFeedHub() }
    single { ChatPromptAssembler(get(), get(), get(), get(), get(), get()) }
    // 会话事件日志（M0，design/功能/Agent运行时/方案.md D3/D5）：写口 = filesDir/session-log，单写者顺序落盘；
    // prompt 快照内容寻址（>8KB gzip）。写失败在实现内吞掉，对生成零影响。
    single<SessionRecorder> {
        val context: Context = get()
        val root = File(context.filesDir, "session-log")
        JsonlSessionRecorder(
            sink = JsonlSessionLog(root, CoroutineScope(SupervisorJob() + Dispatchers.IO)),
            snapshots = PromptSnapshotStore(root),
        )
    }
    // P5：GoalAccess（工具 goal_set/goal_complete 与收口续跑共用；实现走内核 goalFor）。
    single<com.mine.minechat.core.domain.tool.GoalAccess> {
        object : com.mine.minechat.core.domain.tool.GoalAccess {
            private fun access(sessionId: String) = get<ChatGenerationHost>().turnKernel.goalFor(sessionId)
            override fun get(sessionId: String) = access(sessionId).get(sessionId)
            override fun set(sessionId: String, goal: com.mine.minechat.core.model.Goal?) = access(sessionId).set(sessionId, goal)
        }
    }
    // P7 Phase D / 收官：内核单例注册（AppFunctions 经 Koin 取内核，不需要 import feature:chat）
    single<com.mine.minechat.core.kernel.AgentKernel> {
        get<ChatGenerationHost>().turnKernel
    }
    // 任意会话一轮生成（子代理真会话化 A）：实现住本模块，消费方 core:tools 只认 domain 接口。
    // ToolCatalog/ToolDispatcher 用 lazy（ToolCatalog 装配期会取 AgentToolDeps → 本服务，构造环在此断开）。
    // P7 收官：具体型注册为主（ChatTurnExecutor 的 Subagent 分派惰性取它），接口别名转发。
    single {
        val koin = getKoin()
        HeadlessTurnRunner(
            kernel = get<ChatGenerationHost>().turnKernel,
            selection = get(),
            modelRepo = get(),
            providerRepo = get(),
            chatStreamRepo = get(),
            toolCatalog = lazy { koin.get() },
            toolDispatcher = lazy { koin.get() },
            toolDescriptionRepo = get(),
            toolSettingsRepo = get(),
            mcpServerRepo = get(),
            promptAssembler = get(),
            messageRepo = get(),
            sessionRepo = get(),
            assistantRepo = get(),
            settingsRepo = get(),
            events = get(),
            recorder = get(),
        )
    }
    // domain 接口别名（core:tools 消费面）：转发到上面的具体型注册
    single<SessionTurnService> { get<HeadlessTurnRunner>() }
    // 显示端正则脚本流（方案 B 显示通道收集面：四路 Room Flow → 渲染端换肤；sessionRepo 供会话级
    // 注入模式覆盖——SIMPLE 下预设内置脚本不收集，口径同组装侧路线 = 模式唯一权威）
    single { ChatDisplayScripts(get(), get(), get(), get(), get()) }
    // 生成宿主：**生命周期随进程，不随页面进出**（先例 LogcatRecorder）——
    // 生成跑在宿主自己的 scope 上，进 Home 真换页 / 切会话 / 退后台都不中断；ChatViewModel 退化为按
    // nav entry 创建的门面，只转发（见 ChatGenerationHost / ChatViewModel 的 KDoc）。
    // 显式装配：生成管线六依赖以 Kotlin lazy 传入——容器经 getKoin 先行拿到
    // （定义 scope 在本类构造后关闭，lazy 求值不得再走 scope 的 get()），首次生成/编辑才触发实例化，
    // knowledge.db、嵌入/精排 OkHttp、工具组装、提示词管线全部移出冷启动首帧主线程。
    // ⚠ 六件套**必须**继续 Lazy：宿主在首帧（VM 创建）就被求值，改非惰性 = 上述全部回到冷启动首帧。
    // consolidationScheduler（记忆 M1）同口径 Lazy：七件套 = 六件套 + memory.db 首次生成才开。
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
            messageRepo = get(),
            settingsRepo = get(),
            agentEvents = get(),
            skinSnapshots = get(),
            richPreheat = get(),
            providerRepo = lazy { koin.get() },
            chatStreamRepo = lazy { koin.get() },
            toolCatalog = lazy { koin.get() },
            toolDispatcher = lazy { koin.get() },
            toolDescriptionRepo = lazy { koin.get() },
            toolSettingsRepo = lazy { koin.get() },
            mcpServerRepo = lazy { koin.get() },
            promptAssembler = lazy { koin.get() },
            consolidationScheduler = lazy { koin.get() },
            sessionRecorder = lazy { koin.get() },
            feed = get(),
            hooks = get(),
        )
    }
    // 子代理页的会话作用域宿主工厂（主聊天宿主仍是进程单例；只在子代理入口按会话建一份）
    single { ChatScopedHostFactory(getKoin()) }
    // 删除会话唯一用例：取消生成 → 事务删主库子树/config → 清附属存储（memory/todo/schedule/skin）
    // → 内存清场。自带进程级 scope（删除必须比抽屉活得久）。单删/多选删都走这里。
    single { SessionDeletion(get(), get(), get(), get(), get(), get(), get(), get()) }
    // 前后台判定（Phase 2 生成通知）：随宿主在首帧求值创建（可能晚于 MainActivity.onStart ⇒
    // 构造期用进程重要度补种初始值，见其 KDoc），之后全程由 Activity 生命周期回调纠正。
    single { AppForegroundTracker(get()) }
    // 视图状态落盘口（Phase 3 滚动位置）：`chat_view_state` SP 是**权威源本身**（非镜像，故叫 Store 不叫
    // Mirror，同 feature/logcat 的 CrashReportStore 先例）⇒ 不做 core 侧权威、本模块自持。
    // single 而非各自 new：宿主（消息列表位置）与 ChatDrawerViewModel（抽屉位置）**共用同一个实例**，
    // 同一份 SP 句柄一处收口（构造期同步读，见 ChatViewStateStore KDoc）。
    single { ChatViewStateStore(get()) }
    // 深链回跳落点（Phase 2 通知点击 → minechat://chat/{sid}）：无状态、随取随用
    single { ChatSessionNavigator(get(), get()) }
    // 显示换肤快照仓（显示换肤快照方案）：cacheDir/display_cache 每会话一文件的可再生缓存
    // （丢了退回现算，不进备份/导出、不清库）；工厂内顺带把慢名单 SP 仓装进 DisplayRegexTransformer
    // （进程内一次、先于任何换肤计算 ⇒ 冷进程开局即跳过病态脚本）。宿主与 ChatScreen 共用同一实例。
    single {
        val context: Context = get()
        DisplayRegexTransformer.installSlowScriptStore(DisplayRegexSlowListStore(context))
        DisplaySkinSnapshotStore(File(context.cacheDir, "display_cache"))
    }
    // 富内容进程宿主（富内容渲染方案 §3.4，D17 Koin single 同 ChatGenerationHost 先例）：全局唯一
    // WebView（惰性首任务建）+ 协调器 + 快照仓 + 激活态；构造期仅建目录引用与 scope（sweep 后台跑），
    // 首个 WebView/渲染发生在开关打开后的第一块（现网默认关 ⇒ 完全惰性零冷启动成本）。
    // T12 公用桥挂载面：命令集注册制扩展，当前空置。
    single { RichContentHost(get()) }
    // 富内容装载期预恢复：磁盘快照态先于组合回填协调器 + 视口位图
    // 预解码；构造零成本（scope 而已），首调在切会话三装载点之一——现网开关全关时读一次偏好即退出。
    single { RichContentPreheat(get(), get()) }
    // speech 传 Lazy：VM 构造不再解析 SpeechService（它摸 cacheDir + DataStore，聊天页进场即付）
    viewModel { ChatViewModel(get(), speech = lazy { get() }, profiles = get()) }
    viewModelOf(::ChatDrawerViewModel)
    // 子代理会话 sheet VM（T4 真会话化）：只看当前会话名下的子代理（observeByParent + 过程回放）
    viewModelOf(::SubagentViewModel)
    // 提示词注入模式 sheet VM（B5）：当前会话的覆盖值流 + 就地写库；tile 值与 sheet 共用同一实例
    viewModelOf(::PromptModeViewModel)
    // 执行模式页 VM（#65 M0）：runMode/flowId 读·写分流（同注入页口径）
    viewModelOf(::RunModeViewModel)
    // 任务清单进度卡 VM（T2）：会话级内存清单流（零持久化）
    viewModelOf(::TodoViewModel)
    // 定时唤醒（T3 / T1.6）：运行器自持 scope 30s 扫到期；投递统一走内核（source=SCHEDULE），
    // 不再按「会话是否在屏」丢弃，也不再伪造用户发送。
    // **不 createdAtStart**：三件由 ChatWiring 在首个聊天页进场时求值——否则 startKoin 期就把
    // ChatGenerationHost 整张图（ToolCatalog/WorkEnvEngine/SessionRecorder/主题镜像 SP）拉上主线程，
    // 冷启动白付一截（P1-1 StrictMode 实测）。
    single<ScheduleRuntime> { ScheduleRuntime(get()) }
    single<ScheduleWiring> { ScheduleWiring(get(), get<ChatGenerationHost>().programmaticTurns) }
    // 事件喂回 v2（T6 / T1.6）：收 AgentEventBus → 2s 合并 → 内核 submit(source=JOB|SUBAGENT)
    single<AgentEventWiring> { AgentEventWiring(get(), get<ChatGenerationHost>().programmaticTurns) }
}