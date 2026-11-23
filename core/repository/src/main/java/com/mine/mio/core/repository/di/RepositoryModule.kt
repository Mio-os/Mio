package com.mine.mio.core.repository.di

import com.mine.mio.core.database.di.databaseModule
import com.mine.mio.core.datastore.di.dataStoreModule
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SessionForkRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.repository.PetSettingsRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.domain.session.SessionLogSource
import com.mine.mio.core.domain.session.SessionQuery
import com.mine.mio.core.network.di.networkModule
import com.mine.mio.core.repository.AssistantRepositoryImpl
import com.mine.mio.core.repository.AttachmentRepositoryImpl
import com.mine.mio.core.repository.McpServerRepositoryImpl
import com.mine.mio.core.repository.MessageRepositoryImpl
import com.mine.mio.core.repository.RoomTransactionRunner
import com.mine.mio.core.repository.ModelRepositoryImpl
import com.mine.mio.core.repository.PresetRepositoryImpl
import com.mine.mio.core.repository.ProviderRepositoryImpl
import com.mine.mio.core.repository.RegexGroupRepositoryImpl
import com.mine.mio.core.repository.RegexRepositoryImpl
import com.mine.mio.core.repository.SelectionStoreImpl
import com.mine.mio.core.repository.SessionRepositoryImpl
import com.mine.mio.core.repository.SessionForker
import com.mine.mio.core.repository.ConfigRepositoryImpl
import com.mine.mio.core.repository.FlowRepositoryImpl
import com.mine.mio.core.repository.SettingsRepositoryImpl
import com.mine.mio.core.repository.StorageStatsRepositoryImpl
import com.mine.mio.core.repository.ToolDescriptionRepositoryImpl
import com.mine.mio.core.repository.ToolSettingsRepositoryImpl
import com.mine.mio.core.repository.WebSearchSettingsRepositoryImpl
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.repository.UsageStatsRepositoryImpl
import com.mine.mio.core.repository.VoiceProfilesRepositoryImpl
import com.mine.mio.core.repository.PetSettingsRepositoryImpl
import com.mine.mio.core.repository.WorldBookRepositoryImpl
import com.mine.mio.core.repository.SessionQueryImpl
import com.mine.mio.core.session.FileSessionLogSource
import java.io.File
import com.mine.mio.core.repository.security.ApiKeyCipher
import com.mine.mio.core.repository.security.KeystoreApiKeyCipher
import com.mine.mio.core.repository.AutomationRepositoryImpl
import com.mine.mio.core.repository.daylight.AndroidCoarseLocationSource
import com.mine.mio.core.repository.daylight.DaylightCacheStore
import com.mine.mio.core.repository.daylight.DaylightRepositoryImpl
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// 实现层唯一装配点：绑定 core/domain 接口 → 本层实现，并聚合 database / datastore / network 三子模块
val repositoryModule = module {
    single<PetSettingsRepository> { PetSettingsRepositoryImpl(get()) }
    includes(databaseModule, dataStoreModule, networkModule)

    // 提供商 api_key 落盘编解码（Android Keystore AES-256-GCM）
    single<ApiKeyCipher> { KeystoreApiKeyCipher() }
    single<com.mine.mio.core.domain.repository.MediaRepository> {
        com.mine.mio.core.repository.MediaRepositoryImpl(androidContext(), get(), get(), get(), get())
    }

    // 启动指针 DataStore（模型/助手/会话三指针，ChatSelection 消费）
    single<SelectionStore> { SelectionStoreImpl(get()) }

    // 附件文件仓库：唯一的 Context 依赖 = 私有目录根
    single<AttachmentRepository> { AttachmentRepositoryImpl(androidContext(), get(), get()) }
    // 定时唤醒仓库：JSON 文件持久化 filesDir/schedule/schedules.json（独立于主库）
// schedule 存档已退役（schedule_* 工具切 AutomationRepository）
    // 硬连接私密图片实时清理器（avatars/backgrounds）与手动孤儿存储扫描器
    single { com.mine.mio.core.repository.PrivateImageCleaner(androidContext().filesDir, get()) { get<com.mine.mio.core.datastore.SettingsDataStore>().userProfileSnapshot().avatar } }
    single<SettingsRepository> { SettingsRepositoryImpl(get(), get(), get()) }
    // 删提供商/删模型都要同事务清助手侧悬空软引用 ⇒ 都吃 assistantDao + 事务边界
    single<ProviderRepository> { ProviderRepositoryImpl(get(), get(), RoomTransactionRunner(get()), get()) }
    single<ModelRepository> { ModelRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get())) }
    single<AssistantRepository> { AssistantRepositoryImpl(get(), get(), get(), get(), get()) }
    single<ConfigRepository> { ConfigRepositoryImpl(get(), RoomTransactionRunner(get())) }
    single<com.mine.mio.core.domain.tool.SessionPermissionStore> {
        com.mine.mio.core.repository.SessionPermissionStoreImpl(get())
    }
    single<SessionRepository> { SessionRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get())) }
    single { com.mine.mio.core.domain.session.SessionConfigAccess(get(), get()) }
    // 会话分叉/窗口 fork（2026-11-09 派发统一）：侧边栏「创建分支」与子代理派发共用
    single<SessionForkRepository> { SessionForker(get(), get(), get(), get(), RoomTransactionRunner(get())) }
    // 消息修剪后顺手扫子代理孤儿行（sweep 口 = 上面 SessionRepository 的实现）
    single<MessageRepository> { MessageRepositoryImpl(get(), get(), get(), { get<SessionRepository>().sweepOrphanChildren() }, RoomTransactionRunner(get()), get()) }
    single<com.mine.mio.core.domain.session.RunTerminalRepository> {
        com.mine.mio.core.repository.RunTerminalRepositoryImpl(get(), get(), get())
    }
    single<StorageStatsRepository> { StorageStatsRepositoryImpl(get(), get(), get()) }
    single<com.mine.mio.core.domain.repository.StorageCleanerRepository> {
        val media = get<com.mine.mio.core.domain.repository.MediaRepository>()
        com.mine.mio.core.repository.StorageCleanerRepositoryImpl(
            filesDir = androidContext().filesDir,
            sessionDao = get(),
            assistantDao = get(),
            messagePartDao = get(),
            memory = get(),
            imageCleaner = get(),
            isOwnedGalleryImage = { media.ownsLocalImage(it) },
        )
    }
    single<UsageStatsRepository> { UsageStatsRepositoryImpl(get()) }
    single<McpServerRepository> { McpServerRepositoryImpl(get()) }
    single<com.mine.mio.core.domain.repository.AdvancedImageProfileRepository> { com.mine.mio.core.repository.generation.AdvancedImageProfiles(get(), graphs =
        com.mine.mio.core.repository.generation.ComfyWorkflowStore(androidContext().filesDir.resolve("comfy-workflows/image"))) }
    single<com.mine.mio.core.domain.generation.ComfyImageJobs> {
        com.mine.mio.core.repository.generation.ComfyImageJobsImpl(androidContext().filesDir.resolve("comfy-image-jobs"),get(),get(),get())
    }
    single { com.mine.mio.core.repository.generation.VideoWorkFiles(androidContext().filesDir.resolve("videos"),
        androidContext().cacheDir.resolve("video-covers")) }
    single { com.mine.mio.core.repository.generation.VideoTasks(get(), get(), get(), get(), graphs =
        com.mine.mio.core.repository.generation.ComfyWorkflowStore(androidContext().filesDir.resolve("comfy-workflows/video"))) }
    single<com.mine.mio.core.domain.generation.VideoGenerationService> { get<com.mine.mio.core.repository.generation.VideoTasks>() }
    single<com.mine.mio.core.domain.repository.VideoProfileRepository> { com.mine.mio.core.repository.generation.VideoProfiles(get(), graphs =
        com.mine.mio.core.repository.generation.ComfyWorkflowStore(androidContext().filesDir.resolve("comfy-workflows/video"))) }
    single<ToolDescriptionRepository> { ToolDescriptionRepositoryImpl(get()) }
    single<WebSearchSettingsRepository> { WebSearchSettingsRepositoryImpl(get()) }
    single<ToolSettingsRepository> { ToolSettingsRepositoryImpl(get(), get()) }
    single<PresetRepository> { PresetRepositoryImpl(get(), get()) }
    single<WorldBookRepository> { WorldBookRepositoryImpl(get(), get()) }
    single<RegexRepository> { RegexRepositoryImpl(get(), get()) }
    single<RegexGroupRepository> { RegexGroupRepositoryImpl(get()) }
    // 语音配置列表（TTS/ASR 两页签；存储 = provider + model，密钥只在 provider.api_key）
    single<VoiceProfilesRepository> {
        VoiceProfilesRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get()))
    }
    // 流程图资产：Room flow 表，payload 整包 JSON；死引用读侧过滤
    single<FlowRepository> { FlowRepositoryImpl(get()) }
    single<com.mine.mio.core.domain.repository.FlowExecutionRepository> {
        com.mine.mio.core.repository.FlowExecutionRepositoryImpl(get(), get())
    }
    // 会话检索（#72 M3）：消息全文 LIKE + 事件日志；读口与 ChatModule 的 session-log 同根
    single<com.mine.mio.core.domain.session.SessionLogSource> {
        FileSessionLogSource(File(androidContext().filesDir, "session-log"))
    }
    single<com.mine.mio.core.domain.session.HistoryMessages> { com.mine.mio.core.repository.RoomHistoryMessages(get()) }
    single { com.mine.mio.core.domain.session.SessionHistoryQuery(get(), get(), get(), get(), get()) }
    single<SessionQuery> {
        SessionQueryImpl(
            partDao = get(),
            sessionRepo = get(),
            logSource = get(),
        )
    }
    // 自动化任务仓库（2026-11-07）：任务 CRUD + run 历史 + TTL 清扫
    single<com.mine.mio.core.repository.TransactionRunner> { RoomTransactionRunner(get()) }
    single { AutomationRepositoryImpl(get(), get(), get(), get(), get(), get(), get()) }
    single<AutomationRepository> { get<AutomationRepositoryImpl>() }
    single<com.mine.mio.core.domain.automation.AutomationDeliveryLedger> { get<AutomationRepositoryImpl>() }
    // 昼夜日出日落仓库：原生粗定位 + cacheDir 派生缓存 + 本地 NOAA 天文计算
    single<DaylightRepository> {
        DaylightRepositoryImpl(
            locationSource = AndroidCoarseLocationSource(androidContext()),
            cacheStore = DaylightCacheStore(File(androidContext().cacheDir, "daylight_cache.json")),
        )
    }
}
