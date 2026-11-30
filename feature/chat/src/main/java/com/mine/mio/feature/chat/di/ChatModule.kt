package com.mine.mio.feature.chat.di

import android.content.Context
import com.mine.mio.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.mio.core.domain.session.SessionTurnService
import com.mine.mio.feature.chat.ChatDisplayScripts
import com.mine.mio.feature.chat.ChatDrawerViewModel
import com.mine.mio.feature.chat.ChatGenerationHost
import com.mine.mio.feature.chat.ChatScopedHostFactory
import com.mine.mio.feature.chat.ChatSessionNavigator
import com.mine.mio.feature.chat.ChatViewModel
import com.mine.mio.feature.chat.A2uiActionBus
import com.mine.mio.feature.chat.AutomationDeliverWiring
import com.mine.mio.feature.chat.SessionDeletion
import com.mine.mio.feature.chat.message.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.message.DisplayRegexSlowListStore
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.core.contentui.render.FinalMarkdownDiskStore
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import com.mine.mio.feature.chat.attachments.ChatFileViewerViewModel
import com.mine.mio.feature.chat.background.BackgroundCenterViewModel
import com.mine.mio.feature.chat.composer.SessionConfigViewModel
import com.mine.mio.feature.chat.notify.AppForegroundTracker
import com.mine.mio.feature.chat.notify.ChatFailureNotificationPoster
import com.mine.mio.feature.chat.notify.ChatRunNotificationRouter
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

val chatModule = module {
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
            presentation = get(),
            messageRepo = get(),
            settingsRepo = get(),
            skinSnapshots = get(),
            richPreheat = get(),
            finalMarkdown = get(),
            providerRepo = lazy { koin.get() },
            commands = get(), sendCommands = get(), timelineUpdates = get(),
        )
    }
    // 子代理页的会话作用域宿主工厂：主聊天宿主仍是进程单例，只在子代理入口按会话建一份。
    single { ChatScopedHostFactory(getKoin()) }
    // 删除会话唯一用例：取消生成 → 事务删主库子树/config → 清附属存储（memory/todo/schedule/skin）→ 内存清场。
    // 自带进程级 scope（删除必须比抽屉活得久）；单删/多选删都走这里。
    single { SessionDeletion(get(), get(), get(), get(), get()) }
    // 前后台判定（生成通知）：随宿主在首帧求值创建，之后由 Activity 生命周期回调纠正。
    single { AppForegroundTracker(get()) }
    // 轻量终态提醒路由（Step 0-A）：独立于 ChatGenerationHost，在 App 启动期即可附着订阅 run 失败终态。
    single { ChatFailureNotificationPoster(get()) }
    single {
        val poster = get<ChatFailureNotificationPoster>()
        ChatRunNotificationRouter(
            presentation = get(),
            queries = get(),
            isForeground = get<AppForegroundTracker>().isForeground,
            postSystemFailure = poster::postFailure,
        )
    }
    // 视图状态落盘口：chat_view_state SP 是权威源本身，本模块自持；single 使宿主与抽屉 VM 共用同一实例一处收口。
    single { ChatViewStateStore(get()) }
    // 深链回跳落点（通知点击 → mio://chat/{sid}）：无状态、随取随用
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
    viewModel { com.mine.mio.feature.chat.composer.ChatPermissionsViewModel(get(), get()) }
    viewModel { ChatViewModel(get(), speech = lazy { get() }, profiles = get(), displayScripts = get()) }
    viewModel { params -> com.mine.mio.feature.chat.RunInterventionViewModel(params.get(), get(), get(), get(), get(), get(), get()) }
    viewModelOf(::ChatDrawerViewModel)
    // 后台中心 VM：右上角入口三分区（子代理/后台作业/沉淀）三源合一
    viewModelOf(::BackgroundCenterViewModel)
    // 提示词注入模式 sheet VM：当前会话的覆盖值流 + 就地写库；tile 值与 sheet 共用同一实例
    // 执行模式页 VM：runMode/flowId 读·写分流（同注入页口径）
    viewModelOf(::SessionConfigViewModel)
    viewModelOf(::ChatFileViewerViewModel)
    // 自动化 Deliver 轨：编排器发投递请求 → 内核（source=SCHEDULE 同款通道）
    // 不 createdAtStart：由 ChatWiring 在首个聊天页进场时求值，避免 startKoin 期把整张图拉上主线程。
    single<AutomationDeliverWiring> {
        val host = get<ChatGenerationHost>()
        AutomationDeliverWiring(get(), host.sessions::reload)
    }
    // A2UI 卡片交互总线（M2）：A2uiCardHost 拦截器投递 → ChatScreen 挂载点消费成程序化一轮（EXTERNAL）
    single { A2uiActionBus() }
    // A2UI 宿主寄存表（M2.1 修复：宿主出组合域，messageId→host 访问序 LRU 32——出屏不销毁、回屏复用）
    single { com.mine.mio.feature.chat.message.parts.A2uiCardHostRegistry() }
}
