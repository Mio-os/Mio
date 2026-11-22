package com.mine.minechat.core.repository.di

import com.mine.minechat.core.database.di.databaseModule
import com.mine.minechat.core.datastore.di.dataStoreModule
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.domain.repository.DaylightRepository
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SessionForkRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.StorageStatsRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.repository.UsageStatsRepository
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.domain.repository.PetSettingsRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.session.SessionLogSource
import com.mine.minechat.core.domain.session.SessionQuery
import com.mine.minechat.core.network.di.networkModule
import com.mine.minechat.core.repository.AssistantRepositoryImpl
import com.mine.minechat.core.repository.AttachmentRepositoryImpl
import com.mine.minechat.core.repository.McpServerRepositoryImpl
import com.mine.minechat.core.repository.MessageRepositoryImpl
import com.mine.minechat.core.repository.RoomTransactionRunner
import com.mine.minechat.core.repository.ModelRepositoryImpl
import com.mine.minechat.core.repository.PresetRepositoryImpl
import com.mine.minechat.core.repository.ProviderRepositoryImpl
import com.mine.minechat.core.repository.RegexGroupRepositoryImpl
import com.mine.minechat.core.repository.RegexRepositoryImpl
import com.mine.minechat.core.repository.SelectionStoreImpl
import com.mine.minechat.core.repository.SessionRepositoryImpl
import com.mine.minechat.core.repository.SessionForker
import com.mine.minechat.core.repository.ConfigRepositoryImpl
import com.mine.minechat.core.repository.FlowRepositoryImpl
import com.mine.minechat.core.repository.SettingsRepositoryImpl
import com.mine.minechat.core.repository.StorageStatsRepositoryImpl
import com.mine.minechat.core.repository.ToolDescriptionRepositoryImpl
import com.mine.minechat.core.repository.ToolSettingsRepositoryImpl
import com.mine.minechat.core.repository.WebSearchSettingsRepositoryImpl
import com.mine.minechat.core.domain.repository.WebSearchSettingsRepository
import com.mine.minechat.core.repository.UsageStatsRepositoryImpl
import com.mine.minechat.core.repository.VoiceProfilesRepositoryImpl
import com.mine.minechat.core.repository.PetSettingsRepositoryImpl
import com.mine.minechat.core.repository.WorldBookRepositoryImpl
import com.mine.minechat.core.repository.SessionQueryImpl
import com.mine.minechat.core.session.FileSessionLogSource
import java.io.File
import com.mine.minechat.core.repository.security.ApiKeyCipher
import com.mine.minechat.core.repository.security.KeystoreApiKeyCipher
import com.mine.minechat.core.repository.AutomationRepositoryImpl
import com.mine.minechat.core.repository.daylight.AndroidCoarseLocationSource
import com.mine.minechat.core.repository.daylight.DaylightCacheStore
import com.mine.minechat.core.repository.daylight.DaylightRepositoryImpl
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// 实现层唯一装配点：绑定 core/domain 接口 → 本层实现，并聚合 database / datastore / network 三子模块
val repositoryModule = module {
    single<PetSettingsRepository> { PetSettingsRepositoryImpl(get()) }
    includes(databaseModule, dataStoreModule, networkModule)

    // 提供商 api_key 落盘编解码（Android Keystore AES-256-GCM）
    single<ApiKeyCipher> { KeystoreApiKeyCipher() }
    single<com.mine.minechat.core.domain.repository.MediaRepository> {
        com.mine.minechat.core.repository.MediaRepositoryImpl(androidContext(), get(), get(), get(), get())
    }

    // 启动指针 DataStore（模型/助手/会话三指针，ChatSelection 消费）
    single<SelectionStore> { SelectionStoreImpl(get()) }

    // 附件文件仓库：唯一的 Context 依赖 = 私有目录根
    single<AttachmentRepository> { AttachmentRepositoryImpl(androidContext(), get(), get()) }
    // 定时唤醒仓库：JSON 文件持久化 filesDir/schedule/schedules.json（独立于主库）
// schedule 存档已退役（schedule_* 工具切 AutomationRepository）
    single<SettingsRepository> { SettingsRepositoryImpl(get(), get()) }
    // 删提供商/删模型都要同事务清助手侧悬空软引用 ⇒ 都吃 assistantDao + 事务边界
    single<ProviderRepository> { ProviderRepositoryImpl(get(), get(), RoomTransactionRunner(get()), get()) }
    single<ModelRepository> { ModelRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get())) }
    single<AssistantRepository> { AssistantRepositoryImpl(get(), get(), get(), get()) }
    single<ConfigRepository> { ConfigRepositoryImpl(get(), RoomTransactionRunner(get())) }
    single<com.mine.minechat.core.domain.tool.SessionPermissionStore> {
        com.mine.minechat.core.repository.SessionPermissionStoreImpl(get())
    }
    single<SessionRepository> { SessionRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get())) }
    single { com.mine.minechat.core.domain.session.SessionConfigAccess(get(), get()) }
    // 会话分叉/窗口 fork（2026-11-09 派发统一）：侧边栏「创建分支」与子代理派发共用
    single<SessionForkRepository> { SessionForker(get(), get(), get(), get(), RoomTransactionRunner(get())) }
    // 消息修剪后顺手扫子代理孤儿行（sweep 口 = 上面 SessionRepository 的实现）
    single<MessageRepository> { MessageRepositoryImpl(get(), get(), get(), { get<SessionRepository>().sweepOrphanChildren() }, RoomTransactionRunner(get()), get()) }
    single<com.mine.minechat.core.domain.session.RunTerminalRepository> {
        com.mine.minechat.core.repository.RunTerminalRepositoryImpl(get(), get(), get())
    }
    single<StorageStatsRepository> { StorageStatsRepositoryImpl(get(), get(), get()) }
    single<UsageStatsRepository> { UsageStatsRepositoryImpl(get()) }
    single<McpServerRepository> { McpServerRepositoryImpl(get()) }
    single<com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository> { com.mine.minechat.core.repository.generation.AdvancedImageProfiles(get(), graphs =
        com.mine.minechat.core.repository.generation.ComfyWorkflowStore(androidContext().filesDir.resolve("comfy-workflows/image"))) }
    single<com.mine.minechat.core.domain.generation.ComfyImageJobs> {
        com.mine.minechat.core.repository.generation.ComfyImageJobsImpl(androidContext().filesDir.resolve("comfy-image-jobs"),get(),get(),get())
    }
    single { com.mine.minechat.core.repository.generation.VideoWorkFiles(androidContext().filesDir.resolve("videos"),
        androidContext().cacheDir.resolve("video-covers")) }
    single { com.mine.minechat.core.repository.generation.VideoTasks(get(), get(), get(), get(), graphs =
        com.mine.minechat.core.repository.generation.ComfyWorkflowStore(androidContext().filesDir.resolve("comfy-workflows/video"))) }
    single<com.mine.minechat.core.domain.generation.VideoGenerationService> { get<com.mine.minechat.core.repository.generation.VideoTasks>() }
    single<com.mine.minechat.core.domain.repository.VideoProfileRepository> { com.mine.minechat.core.repository.generation.VideoProfiles(get(), graphs =
        com.mine.minechat.core.repository.generation.ComfyWorkflowStore(androidContext().filesDir.resolve("comfy-workflows/video"))) }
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
    single<com.mine.minechat.core.domain.repository.FlowExecutionRepository> {
        com.mine.minechat.core.repository.FlowExecutionRepositoryImpl(get(), get())
    }
    // 会话检索（#72 M3）：消息全文 LIKE + 事件日志；读口与 ChatModule 的 session-log 同根
    single<com.mine.minechat.core.domain.session.SessionLogSource> {
        FileSessionLogSource(File(androidContext().filesDir, "session-log"))
    }
    single<com.mine.minechat.core.domain.session.HistoryMessages> { com.mine.minechat.core.repository.RoomHistoryMessages(get()) }
    single { com.mine.minechat.core.domain.session.SessionHistoryQuery(get(), get(), get(), get(), get()) }
    single<SessionQuery> {
        SessionQueryImpl(
            partDao = get(),
            sessionRepo = get(),
            logSource = get(),
        )
    }
    // 自动化任务仓库（2026-11-07）：任务 CRUD + run 历史 + TTL 清扫
    single<com.mine.minechat.core.repository.TransactionRunner> { RoomTransactionRunner(get()) }
    single { AutomationRepositoryImpl(get(), get(), get(), get(), get(), get(), get()) }
    single<AutomationRepository> { get<AutomationRepositoryImpl>() }
    single<com.mine.minechat.core.domain.automation.AutomationDeliveryLedger> { get<AutomationRepositoryImpl>() }
    // 昼夜日出日落仓库：原生粗定位 + cacheDir 派生缓存 + 本地 NOAA 天文计算
    single<DaylightRepository> {
        DaylightRepositoryImpl(
            locationSource = AndroidCoarseLocationSource(androidContext()),
            cacheStore = DaylightCacheStore(File(androidContext().cacheDir, "daylight_cache.json")),
        )
    }
}
