package com.mine.mio.core.repository.di

import com.mine.mio.core.datastore.PropertiesSyncMirrorPrefs
import com.mine.mio.core.datastore.SettingsDataStore
import com.mine.mio.core.datastore.SyncMirrorPrefs
import com.mine.mio.core.domain.automation.AutomationDeliveryLedger
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.FlowExecutionRepository
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PetSettingsRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionForkRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.domain.session.HistoryMessages
import com.mine.mio.core.domain.session.RunTerminalRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionHistoryQuery
import com.mine.mio.core.domain.session.SessionLogSource
import com.mine.mio.core.domain.session.SessionQuery
import com.mine.mio.core.domain.tool.SessionPermissionStore
import com.mine.mio.core.repository.AssistantRepositoryImpl
import com.mine.mio.core.repository.AttachmentRepositoryImpl
import com.mine.mio.core.repository.AutomationRepositoryImpl
import com.mine.mio.core.repository.ConfigRepositoryImpl
import com.mine.mio.core.repository.FlowExecutionRepositoryImpl
import com.mine.mio.core.repository.FlowRepositoryImpl
import com.mine.mio.core.repository.McpServerRepositoryImpl
import com.mine.mio.core.repository.MediaRepositoryImpl
import com.mine.mio.core.repository.MessageRepositoryImpl
import com.mine.mio.core.repository.ModelRepositoryImpl
import com.mine.mio.core.repository.PetSettingsRepositoryImpl
import com.mine.mio.core.repository.PresetRepositoryImpl
import com.mine.mio.core.repository.PrivateImageCleaner
import com.mine.mio.core.repository.ProviderRepositoryImpl
import com.mine.mio.core.repository.RegexGroupRepositoryImpl
import com.mine.mio.core.repository.RegexRepositoryImpl
import com.mine.mio.core.repository.RoomHistoryMessages
import com.mine.mio.core.repository.RoomTransactionRunner
import com.mine.mio.core.repository.RunTerminalRepositoryImpl
import com.mine.mio.core.repository.SelectionStoreImpl
import com.mine.mio.core.repository.SessionForker
import com.mine.mio.core.repository.SessionPermissionStoreImpl
import com.mine.mio.core.repository.SessionQueryImpl
import com.mine.mio.core.repository.SessionRepositoryImpl
import com.mine.mio.core.repository.SettingsRepositoryImpl
import com.mine.mio.core.repository.StorageCleanerRepositoryImpl
import com.mine.mio.core.repository.StorageStatsRepositoryImpl
import com.mine.mio.core.repository.ToolDescriptionRepositoryImpl
import com.mine.mio.core.repository.ToolSettingsRepositoryImpl
import com.mine.mio.core.repository.TransactionRunner
import com.mine.mio.core.repository.UsageStatsRepositoryImpl
import com.mine.mio.core.repository.VoiceProfilesRepositoryImpl
import com.mine.mio.core.repository.WebSearchSettingsRepositoryImpl
import com.mine.mio.core.repository.WorldBookRepositoryImpl
import com.mine.mio.core.repository.daylight.CoarseLocationSource
import com.mine.mio.core.repository.daylight.DaylightCacheStore
import com.mine.mio.core.repository.daylight.DaylightRepositoryImpl
import com.mine.mio.core.repository.daylight.NoOpCoarseLocationSource
import com.mine.mio.core.repository.generation.AdvancedImageProfiles
import com.mine.mio.core.repository.generation.ComfyImageJobsImpl
import com.mine.mio.core.repository.generation.ComfyWorkflowStore
import com.mine.mio.core.repository.generation.DefaultVideoFileInspector
import com.mine.mio.core.repository.generation.ImageProfileKeys
import com.mine.mio.core.repository.generation.VideoFileInspector
import com.mine.mio.core.repository.generation.VideoProfileKeys
import com.mine.mio.core.repository.generation.VideoProfiles
import com.mine.mio.core.repository.generation.VideoTasks
import com.mine.mio.core.repository.generation.VideoWorkFiles
import com.mine.mio.core.repository.security.ApiKeyCipher
import com.mine.mio.core.repository.security.LocalFileAesKeyCipher
import com.mine.mio.core.repository.util.ImageBoundsDecoder
import com.mine.mio.core.repository.util.MediaContentReader
import com.mine.mio.core.repository.util.NoOpImageBoundsDecoder
import com.mine.mio.core.repository.util.NoOpMediaContentReader
import com.mine.mio.core.session.FileSessionLogSource
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.module
import java.io.File

// 跨平台仓储目录根：Android 由 core:repository-android 映射到 Context.filesDir/cacheDir/noBackupFilesDir，
// 桌面 / 服务器 JVM 直接传入用户数据目录。
data class RepositoryPaths(
    val filesDir: File,
    val cacheDir: File,
    val noBackupDir: File = filesDir,
)

// 纯 JVM 仓储装配点：绑定全部 core:domain 仓库接口到实现，零 Android Context 依赖。
// 宿主需同时装配 database / datastore / network 子模块（Android 由 core:repository-android 的 repositoryModule 聚合）。
fun repositoryCoreModule(
    paths: Scope.() -> RepositoryPaths,
    cipher: Scope.(RepositoryPaths) -> ApiKeyCipher = { p ->
        LocalFileAesKeyCipher(File(p.noBackupDir, "keys/provider-api.key"))
    },
    imageProfileKeys: Scope.(RepositoryPaths) -> ImageProfileKeys = { p ->
        ImageProfileKeys.fromFile(File(p.noBackupDir, "keys/advanced-image.key"))
    },
    videoProfileKeys: Scope.(RepositoryPaths) -> VideoProfileKeys = { p ->
        VideoProfileKeys.fromFile(File(p.noBackupDir, "keys/video-profile.key"))
    },
    mediaPrefs: Scope.(RepositoryPaths) -> SyncMirrorPrefs = { p ->
        PropertiesSyncMirrorPrefs(File(p.filesDir, "prefs"))
    },
    locationSource: Scope.() -> CoarseLocationSource = { NoOpCoarseLocationSource },
    mediaContentReader: Scope.() -> MediaContentReader = { NoOpMediaContentReader },
    imageBoundsDecoder: Scope.() -> ImageBoundsDecoder = { NoOpImageBoundsDecoder },
    videoFileInspector: Scope.() -> VideoFileInspector = { DefaultVideoFileInspector },
): Module = module {
    single<PetSettingsRepository> { PetSettingsRepositoryImpl(get()) }

    single<ApiKeyCipher> { cipher(paths()) }
    single {
        val p = paths()
        MediaRepositoryImpl(
            filesDir = p.filesDir,
            noBackupDir = p.noBackupDir,
            prefs = mediaPrefs(p),
            cipher = get(),
            messageParts = get(),
            providers = get(),
            models = get(),
            contentReader = mediaContentReader(),
            boundsDecoder = imageBoundsDecoder(),
        )
    }
    single<MediaRepository>(named("local_backend")) { get<MediaRepositoryImpl>() }
    single<MediaRepository> { get<MediaRepositoryImpl>() }

    // 启动指针 DataStore（模型/助手/会话三指针，ChatSelection 消费）
    single { SelectionStoreImpl(get()) }
    single<SelectionStore> { get<SelectionStoreImpl>() }

    // 附件文件仓库
    single { AttachmentRepositoryImpl(paths().filesDir, get(), get()) }
    single<AttachmentRepository> { get<AttachmentRepositoryImpl>() }
    // 硬连接私密图片实时清理器（avatars/backgrounds）与手动孤儿存储扫描器
    single { PrivateImageCleaner(paths().filesDir, get()) { get<SettingsDataStore>().userProfileSnapshot().avatar } }
    single<SettingsRepository> { SettingsRepositoryImpl(get(), get(), get()) }
    single { ProviderRepositoryImpl(get(), get(), RoomTransactionRunner(get()), get()) }
    single<ProviderRepository> { get<ProviderRepositoryImpl>() }
    single { ModelRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get())) }
    single<ModelRepository> { get<ModelRepositoryImpl>() }
    single { AssistantRepositoryImpl(get(), get(), get(), get(), get()) }
    single<AssistantRepository> { get<AssistantRepositoryImpl>() }
    single { ConfigRepositoryImpl(get(), RoomTransactionRunner(get())) }
    single<ConfigRepository> { get<ConfigRepositoryImpl>() }
    single<SessionPermissionStore> { SessionPermissionStoreImpl(get()) }
    single { SessionRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get())) }
    single<SessionRepository> { get<SessionRepositoryImpl>() }
    single { SessionConfigAccess(get(), get()) }
    single { SessionForker(get(), get(), get(), get(), RoomTransactionRunner(get())) }
    single<SessionForkRepository> { get<SessionForker>() }
    single {
        MessageRepositoryImpl(get(), get(), get(), { get<SessionRepository>().sweepOrphanChildren() }, RoomTransactionRunner(get()), get())
    }
    single<MessageRepository> { get<MessageRepositoryImpl>() }
    single<RunTerminalRepository> { RunTerminalRepositoryImpl(get(), get(), get()) }
    single { StorageStatsRepositoryImpl(get(), get(), get()) }
    single<StorageStatsRepository> { get<StorageStatsRepositoryImpl>() }
    single {
        val media = get<MediaRepository>(named("local_backend"))
        StorageCleanerRepositoryImpl(
            filesDir = paths().filesDir,
            sessionDao = get(),
            assistantDao = get(),
            messagePartDao = get(),
            memory = get(),
            imageCleaner = get(),
            isOwnedGalleryImage = { media.ownsLocalImage(it) },
        )
    }
    single<StorageCleanerRepository> { get<StorageCleanerRepositoryImpl>() }
    single { UsageStatsRepositoryImpl(get()) }
    single<UsageStatsRepository> { get<UsageStatsRepositoryImpl>() }
    single { McpServerRepositoryImpl(get()) }
    single<McpServerRepository> { get<McpServerRepositoryImpl>() }
    single<AdvancedImageProfileRepository>(named("local_backend")) {
        val p = paths()
        AdvancedImageProfiles(
            store = get(),
            keys = imageProfileKeys(p),
            graphs = ComfyWorkflowStore(p.filesDir.resolve("comfy-workflows/image")),
        )
    }
    single<AdvancedImageProfileRepository> { get<AdvancedImageProfileRepository>(named("local_backend")) }
    single<ComfyImageJobs>(named("local_backend")) {
        ComfyImageJobsImpl(
            paths().filesDir.resolve("comfy-image-jobs"),
            get(),
            get(),
            get(),
        )
    }
    single<ComfyImageJobs> { get<ComfyImageJobs>(named("local_backend")) }
    single {
        val p = paths()
        val inspector = videoFileInspector()
        VideoWorkFiles(
            root = p.filesDir.resolve("videos"),
            covers = p.cacheDir.resolve("video-covers"),
            inspect = inspector::inspect,
        )
    }
    single {
        VideoTasks(
            get(), get(), get(), get(),
            graphs = ComfyWorkflowStore(paths().filesDir.resolve("comfy-workflows/video")),
        )
    }
    single<VideoGenerationService>(named("local_backend")) { get<VideoTasks>() }
    single<VideoGenerationService> { get<VideoTasks>() }
    single<VideoProfileRepository>(named("local_backend")) {
        val p = paths()
        VideoProfiles(
            store = get(),
            keys = videoProfileKeys(p),
            graphs = ComfyWorkflowStore(p.filesDir.resolve("comfy-workflows/video")),
        )
    }
    single<VideoProfileRepository> { get<VideoProfileRepository>(named("local_backend")) }
    single { ToolDescriptionRepositoryImpl(get()) }
    single<ToolDescriptionRepository> { get<ToolDescriptionRepositoryImpl>() }
    single { WebSearchSettingsRepositoryImpl(get()) }
    single<WebSearchSettingsRepository>(named("local_backend")) { get<WebSearchSettingsRepositoryImpl>() }
    single<WebSearchSettingsRepository> { get<WebSearchSettingsRepositoryImpl>() }
    single { ToolSettingsRepositoryImpl(get(), get()) }
    single<ToolSettingsRepository> { get<ToolSettingsRepositoryImpl>() }
    single { PresetRepositoryImpl(get(), get()) }
    single<PresetRepository> { get<PresetRepositoryImpl>() }
    single { WorldBookRepositoryImpl(get(), get()) }
    single<WorldBookRepository> { get<WorldBookRepositoryImpl>() }
    single { RegexRepositoryImpl(get(), get()) }
    single<RegexRepository> { get<RegexRepositoryImpl>() }
    single { RegexGroupRepositoryImpl(get()) }
    single<RegexGroupRepository> { get<RegexGroupRepositoryImpl>() }
    single<VoiceProfilesRepository>(named("local_backend")) {
        VoiceProfilesRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get()))
    }
    single<VoiceProfilesRepository> { get<VoiceProfilesRepository>(named("local_backend")) }
    single { FlowRepositoryImpl(get()) }
    single<FlowRepository> { get<FlowRepositoryImpl>() }
    single { FlowExecutionRepositoryImpl(get(), get()) }
    single<FlowExecutionRepository> { get<FlowExecutionRepositoryImpl>() }
    single { FileSessionLogSource(File(paths().filesDir, "session-log")) }
    single<SessionLogSource> { get<FileSessionLogSource>() }
    single<HistoryMessages> { RoomHistoryMessages(get()) }
    single { SessionHistoryQuery(get(), get(), get(), get(), get()) }
    single<SessionQuery> {
        SessionQueryImpl(
            partDao = get(),
            sessionRepo = get(),
            logSource = get(),
        )
    }
    single<TransactionRunner> { RoomTransactionRunner(get()) }
    single { AutomationRepositoryImpl(get(), get(), get(), get(), get(), get(), get()) }
    single<AutomationRepository> { get<AutomationRepositoryImpl>() }
    single<AutomationDeliveryLedger> { get<AutomationRepositoryImpl>() }
    single<DaylightRepository> {
        DaylightRepositoryImpl(
            locationSource = locationSource(),
            cacheStore = DaylightCacheStore(File(paths().cacheDir, "daylight_cache.json")),
        )
    }
}
