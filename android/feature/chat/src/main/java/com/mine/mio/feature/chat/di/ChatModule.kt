package com.mine.mio.feature.chat.di

import android.content.Context
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.prompt.regex.DisplayRegexTransformer
import com.mine.mio.feature.chat.ChatDisplayScripts
import com.mine.mio.feature.chat.ChatDrawerViewModel
import com.mine.mio.feature.chat.ChatGenerationHost
import com.mine.mio.feature.chat.ChatScopedHostFactory
import com.mine.mio.feature.chat.ChatSessionNavigator
import com.mine.mio.feature.chat.ChatViewModel
import com.mine.mio.feature.chat.A2uiActionBus
import com.mine.mio.feature.chat.AutomationDeliverWiring
import com.mine.mio.feature.chat.SessionDeletion
import com.mine.mio.feature.chat.pipeline.DisplaySkinSnapshotStore
import com.mine.mio.feature.chat.pipeline.DisplayRegexSlowListStore
import com.mine.mio.feature.chat.pipeline.FinalMarkdownCache
import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.mio.feature.chat.attachments.ChatFileViewerViewModel
import com.mine.mio.feature.chat.background.BackgroundCenterViewModel
import com.mine.mio.feature.chat.composer.SessionConfigViewModel
import com.mine.mio.feature.chat.notify.AppForegroundTracker
import com.mine.mio.feature.chat.notify.ChatFailureNotificationPoster
import com.mine.mio.feature.chat.notify.ChatRunNotificationRouter
import com.mine.mio.feature.chat.viewstate.ChatViewStateStore
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import java.io.File

val chatModule = module {
    // 显示端正则脚本流：Room Flow → 渲染端纯显示换肤。
    single {
        val api = get<MioApi>()
        ChatDisplayScripts(
            selection = get(),
            assistantRepo = api.chat.assistants,
            regexRepo = api.assets.regexes,
            sessionRepo = api.chat.sessions,
            configRepo = api.chat.config,
        )
    }
    // 生成宿主：生命周期随进程不随页面，生成跑在宿主自己的 scope 上，切页/切会话/退后台都不中断。
    // providerRepo 必须 Lazy：宿主在首帧（VM 创建）就被求值，改非惰性会把重活拉回冷启动首帧。
    single {
        val koin = getKoin()
        val api = get<MioApi>()
        ChatGenerationHost(
            application = get(),
            foreground = get(),
            viewState = get(),
            selection = get(),
            modelRepo = api.chat.models,
            assistantRepo = api.chat.assistants,
            sessionRepo = api.chat.sessions,
            presentation = api.agent.presentation,
            messageRepo = api.chat.messages,
            settingsRepo = get(),
            skinSnapshots = get(),
            finalMarkdown = get(),
            providerRepo = lazy { koin.get<MioApi>().chat.providers },
            commands = api.agent.commands,
            sendCommands = api.chat.sessionSend,
            timelineUpdates = api.agent.timelineUpdates,
            mediaRepo = api.media.library,
            nodeFiles = api.assets.nodeFiles,
            attachmentRepo = api.assets.attachments,
            slashRegistry = getOrNull(),
            a2uiPreheater = com.mine.mio.feature.chat.message.parts.A2uiColdPreheater(get(), get(), get()),
        )
    }
    // 子代理页的会话作用域宿主工厂：主聊天宿主仍是进程单例，只在子代理入口按会话建一份；切节点时清场防泄漏。
    single {
        val factory = ChatScopedHostFactory(getKoin())
        get<com.mine.mio.core.domain.remote.NodeCacheRegistry>().registerOnSwitch { _, _ -> factory.clearAll() }
        factory
    }
    // 删除会话唯一用例：取消生成 → 事务删主库子树/config → 清附属存储（memory/todo/schedule/skin）→ 内存清场。
    // 自带进程级 scope（删除必须比抽屉活得久）；单删/多选删都走这里。
    single {
        val api = get<MioApi>()
        SessionDeletion(
            host = get(),
            commands = api.chat.sessionLifecycle,
            sessions = api.chat.sessions,
            selection = get(),
            skinSnapshots = get(),
        )
    }
    // 前后台判定（生成通知）：随宿主在首帧求值创建，之后由 Activity 生命周期回调纠正。
    single { AppForegroundTracker(get()) }
    // 轻量终态提醒路由（Step 0-A）：独立于 ChatGenerationHost，在 App 启动期即可附着订阅 run 失败终态。
    single { ChatFailureNotificationPoster(get()) }
    single {
        val api = get<MioApi>()
        val poster = get<ChatFailureNotificationPoster>()
        ChatRunNotificationRouter(
            presentation = api.agent.presentation,
            queries = api.agent.queries,
            isForeground = get<AppForegroundTracker>().isForeground,
            postSystemFailure = poster::postFailure,
        )
    }
    // 视图状态落盘口：按 nodeId 分桶（本机保原名，远端独立 SP），删节点级联清盘。
    single {
        val selection = get<com.mine.mio.core.domain.ChatSelection>()
        val store = ChatViewStateStore(get(), currentNodeIdProvider = { selection.activeNodeId.value })
        get<com.mine.mio.core.domain.remote.NodeCacheRegistry>().registerOnDelete { deletedNodeId ->
            store.deleteNodeState(deletedNodeId)
        }
        store
    }
    // 深链回跳落点（通知点击 → mio://chat/{sid}）：无状态、随取随用
    single {
        ChatSessionNavigator(
            sessionRepo = get<MioApi>().chat.sessions,
            selection = get(),
        )
    }
    // 显示换肤快照仓：按 nodeId 落 `cacheDir/nodes/<nodeId>/display_skin/`，慢脚本黑名单同步按 nodeId 分桶。
    single {
        val context: Context = get()
        val selection = get<com.mine.mio.core.domain.ChatSelection>()
        val layout = get<com.mine.mio.core.domain.remote.NodeStorageLayout>()
        val registry = get<com.mine.mio.core.domain.remote.NodeCacheRegistry>()
        val slowListStore = DisplayRegexSlowListStore(context, currentNodeIdProvider = { selection.activeNodeId.value })
        DisplayRegexTransformer.installSlowScriptStore(slowListStore)
        registry.registerOnDelete { deletedNodeId -> slowListStore.deleteNodeState(deletedNodeId) }
        DisplaySkinSnapshotStore(
            dirProvider = { layout.displaySkinDir(selection.activeNodeId.value) },
            currentNodeIdProvider = { selection.activeNodeId.value },
        )
    }
    // 富内容全屏 WebView 宿主（仅按需全屏打开 HTML / Mermaid 时懒创建 WebView，零冷启动成本）。
    single { RichContentHost(get()) }
    single { FinalMarkdownDiskStore(File(get<Context>().cacheDir, "final_markdown")) }
    single {
        val registry = get<com.mine.mio.core.domain.remote.NodeCacheRegistry>()
        val cache = FinalMarkdownCache(get())
        com.mine.mio.core.mediaview.MediaImageNodeCaches.onNodeSwitched(
            get<com.mine.mio.core.domain.ChatSelection>().activeNodeId.value,
        )
        // 切节点统一清场：会话显示参数映射、显示正则换肤缓存、公共渲染 L0 及媒体图缓存归口在此（不再搭车 A2UI 工厂）。
        registry.registerOnSwitch { _, next ->
            cache.clearOnNodeSwitch()
            com.mine.mio.feature.chat.pipeline.DisplayRegexPartCache.clear()
            com.mine.mio.core.contentui.ContentUiNodeCaches.clearOnNodeSwitch()
            com.mine.mio.core.mediaview.MediaImageNodeCaches.onNodeSwitched(next)
        }
        cache
    }
    // speech 传 Lazy：VM 构造不再解析 SpeechService（它摸 cacheDir + DataStore）
    viewModel {
        val api = get<MioApi>()
        com.mine.mio.feature.chat.composer.ChatPermissionsViewModel(
            permissions = api.agent.permissions,
            interactions = api.agent.interactions,
            selection = get(),
        )
    }
    viewModel {
        val api = get<MioApi>()
        ChatViewModel(
            host = get(),
            speech = lazy { get() },
            profiles = api.media.voiceProfiles,
            displayScripts = get(),
        )
    }
    viewModel {
        val api = get<MioApi>()
        ChatDrawerViewModel(
            selection = get(),
            sessionRepo = api.chat.sessions,
            workspaceRepo = api.assets.workspaces,
            workEnvRepo = api.assets.workEnvs,
            assistantRepo = api.chat.assistants,
            memoryRepo = api.assets.memory,
            viewState = get(),
            sessionDeletion = get<SessionDeletion>(),
            daylightRepo = get(),
            configRepo = api.chat.config,
        )
    }
    // 后台中心 VM：右上角入口三分区（子代理/后台作业/沉淀）三源合一
    viewModel {
        val api = get<MioApi>()
        BackgroundCenterViewModel(
            selection = get(),
            sessions = api.chat.sessions,
            jobCenter = api.agent.backgroundJobs,
            presentation = api.agent.presentation,
            sessionDeletion = get<SessionDeletion>(),
        )
    }
    // 会话配置页 VM：绑定/压缩读·写分流
    viewModel {
        val api = get<MioApi>()
        SessionConfigViewModel(
            configs = get(),
            assistantRepo = api.chat.assistants,
            sessionRepo = api.chat.sessions,
            presetRepo = api.assets.presets,
            regexRepo = api.assets.regexGroups,
            workspaceRepo = api.assets.workspaces,
            serverNodes = getOrNull(),
        )
    }
    viewModel { ChatFileViewerViewModel(nodeFiles = get<MioApi>().assets.nodeFiles) }
    // 自动化 Deliver 轨：编排器发投递请求 → 内核（source=SCHEDULE 同款通道）
    // 不 createdAtStart：由 ChatWiring 在首个聊天页进场时求值，避免 startKoin 期把整张图拉上主线程。
    single<AutomationDeliverWiring> {
        val api = get<MioApi>()
        val host = get<ChatGenerationHost>()
        AutomationDeliverWiring(api.automation.resultNotices, host.sessions::reload)
    }
    // A2UI 卡片交互总线（M2）：A2uiCardHost 拦截器投递 → ChatScreen 挂载点消费成程序化一轮（EXTERNAL）
    single { A2uiActionBus() }
    // A2UI 宿主寄存表（M2.1 修复：宿主出组合域，messageId→host 访问序 LRU 32——出屏不销毁、回屏复用；切节点自动清场）
    single {
        val registry = get<com.mine.mio.core.domain.remote.NodeCacheRegistry>()
        val hosts = com.mine.mio.feature.chat.message.parts.A2uiCardHostRegistry()
        registry.registerOnSwitch { _, _ -> hosts.clear() }
        hosts
    }
}
