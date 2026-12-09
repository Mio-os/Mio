package com.mine.mio.core.repository.di

import com.mine.mio.core.domain.automation.AutomationDeliveryLedger
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.NodeFileRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionForkRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.repository.MessagePartType
import com.mine.mio.core.repository.NodeFileRepositoryImpl
import kotlinx.coroutines.flow.first
import com.mine.mio.core.domain.session.HistoryMessages
import com.mine.mio.core.domain.session.RunTerminalRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionHistoryQuery
import com.mine.mio.core.domain.session.SessionLogSource
import com.mine.mio.core.domain.session.SessionQuery
import com.mine.mio.core.domain.tool.SessionPermissionStore
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.repository.AssistantRepositoryImpl
import com.mine.mio.core.repository.AttachmentRepositoryImpl
import com.mine.mio.core.repository.AutomationRepositoryImpl
import com.mine.mio.core.repository.ConfigRepositoryImpl
import com.mine.mio.core.repository.McpServerRepositoryImpl
import com.mine.mio.core.repository.MediaRepositoryImpl
import com.mine.mio.core.repository.MessagePartBlobStore
import com.mine.mio.core.repository.MessageRepositoryImpl
import com.mine.mio.core.repository.ModelRepositoryImpl
import com.mine.mio.core.repository.PresetRepositoryImpl
import com.mine.mio.core.repository.PrivateImageCleaner
import com.mine.mio.core.repository.ProviderRepositoryImpl
import com.mine.mio.core.repository.RegexGroupRepositoryImpl
import com.mine.mio.core.repository.RegexRepositoryImpl
import com.mine.mio.core.repository.RoomHistoryMessages
import com.mine.mio.core.repository.RoomTransactionRunner
import com.mine.mio.core.repository.RunTerminalRepositoryImpl
import com.mine.mio.core.repository.ServerSelectionStoreImpl
import com.mine.mio.core.repository.ServerUserProfileRepositoryImpl
import com.mine.mio.core.repository.SessionForker
import com.mine.mio.core.repository.SessionPermissionStoreImpl
import com.mine.mio.core.repository.SessionQueryImpl
import com.mine.mio.core.repository.SessionRepositoryImpl
import com.mine.mio.core.repository.StorageCleanerRepositoryImpl
import com.mine.mio.core.repository.StorageStatsRepositoryImpl
import com.mine.mio.core.repository.ToolDescriptionRepositoryImpl
import com.mine.mio.core.repository.ToolSettingsRepositoryImpl
import com.mine.mio.core.repository.TransactionRunner
import com.mine.mio.core.repository.UsageLedgerRecorder
import com.mine.mio.core.repository.UsageStatsRepositoryImpl
import com.mine.mio.core.repository.VoiceProfilesRepositoryImpl
import com.mine.mio.core.repository.WebSearchSettingsRepositoryImpl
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

// 纯 JVM 服务端业务仓储装配点：绑定全部无头业务仓库接口，零 Android Context、零客户端 DataStore 依赖。
// 宿主需同时装配 database / network 子模块（Android 客户端额外装配 clientPrefsModule）。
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
    locationSource: Scope.() -> CoarseLocationSource = { NoOpCoarseLocationSource },
    mediaContentReader: Scope.() -> MediaContentReader = { NoOpMediaContentReader },
    imageBoundsDecoder: Scope.() -> ImageBoundsDecoder = { NoOpImageBoundsDecoder },
    videoFileInspector: Scope.() -> VideoFileInspector = { DefaultVideoFileInspector },
    initialUserProfile: Scope.() -> UserProfile = { UserProfile() },
    onUserProfileChanged: Scope.() -> ((UserProfile) -> Unit) = { {} },
    referencedBackgrounds: Scope.() -> (() -> Collection<String>) = { { emptyList() } },
): Module = module {
    single<ApiKeyCipher> { cipher(paths()) }
    single {
        val p = paths()
        MediaRepositoryImpl(
            filesDir = p.filesDir,
            noBackupDir = p.noBackupDir,
            settingsDao = get(),
            cipher = get(),
            messageParts = get(),
            providers = get(named("local_backend")),
            models = get(named("local_backend")),
            contentReader = mediaContentReader(),
            boundsDecoder = imageBoundsDecoder(),
        )
    }
    single<MediaRepository>(named("local_backend")) { get<MediaRepositoryImpl>() }
    single<MediaRepository> { get<MediaRepositoryImpl>() }

    // 服务端默认选中指针（落盘 mio.db server_setting；Android 客户端由 clientPrefsModule 覆盖为 DataStore+StartupMirror）
    single { ServerSelectionStoreImpl(get()) }
    single<SelectionStore>(named("local_backend")) { get<ServerSelectionStoreImpl>() }
    single<SelectionStore> { get<ServerSelectionStoreImpl>() }

    // 附件文件仓库
    single { AttachmentRepositoryImpl(paths().filesDir, get(), get(named("local_backend"))) }
    single<AttachmentRepository>(named("local_backend")) { get<AttachmentRepositoryImpl>() }
    single<AttachmentRepository> { get<AttachmentRepositoryImpl>() }
    single {
        val p = paths()
        val koin = getKoin()
        val partDao = get<MessagePartDao>()
        NodeFileRepositoryImpl(
            filesDir = p.filesDir,
            allowedRootsProvider = {
                val wsRepo = koin.getOrNull<com.mine.mio.core.domain.repository.WorkspaceRepository>(named("local_backend"))
                    ?: koin.getOrNull<com.mine.mio.core.domain.repository.WorkspaceRepository>()
                val envRepo = koin.getOrNull<WorkEnvRepository>(named("local_backend"))
                    ?: koin.getOrNull<WorkEnvRepository>()
                buildList {
                    add(p.filesDir)
                    wsRepo?.workspaces?.first().orEmpty()
                        .mapNotNull { ws -> ws.path.takeIf { it.isNotBlank() }?.let(::File) }
                        .forEach(::add)
                    envRepo?.workEnvs?.first().orEmpty()
                        .mapNotNull { env -> env.hostPath.takeIf { it.isNotBlank() }?.let(::File) }
                        .forEach(::add)
                    runCatching { envRepo?.browseRoots("") }.getOrNull()?.let { roots ->
                        roots.defaultPath.takeIf { it.isNotBlank() }?.let { add(File(it)) }
                        roots.roots.filter { it.accessible && it.path.isNotBlank() }
                            .forEach { add(File(it.path)) }
                    }
                }
            },
            registeredPathChecker = { canonical ->
                partDao.loadAllAttachmentPaths(listOf(MessagePartType.DELIVERABLE, MessagePartType.DOCUMENT)).any { raw ->
                    val resolved = AttachmentPaths.localPathOf(raw) ?: raw.takeIf { it.startsWith("/") }
                    resolved != null && runCatching { File(resolved).canonicalPath == canonical }.getOrDefault(false)
                }
            },
        )
    }
    single<NodeFileRepository>(named("local_backend")) { get<NodeFileRepositoryImpl>() }
    single<NodeFileRepository> { get<NodeFileRepositoryImpl>() }
    // 硬连接私密图片实时清理器（avatars/backgrounds）与服务端节点用户档案仓库（落盘 mio.db server_setting）
    single {
        val koin = getKoin()
        PrivateImageCleaner(
            filesDir = paths().filesDir,
            assistantDao = get(),
            userAvatarProvider = {
                koin.getOrNull<UserProfileRepository>(named("local_backend"))?.userProfileSnapshot()?.avatar.orEmpty()
            },
            backgroundPathsProvider = referencedBackgrounds(),
        )
    }
    single { ServerUserProfileRepositoryImpl(get(), get(), initialUserProfile(), onUserProfileChanged()) }
    single<UserProfileRepository>(named("local_backend")) { get<ServerUserProfileRepositoryImpl>() }
    single<UserProfileRepository> { get<ServerUserProfileRepositoryImpl>() }
    single { ProviderRepositoryImpl(get(), get(), RoomTransactionRunner(get()), get()) }
    single<ProviderRepository>(named("local_backend")) { get<ProviderRepositoryImpl>() }
    single<ProviderRepository> { get<ProviderRepositoryImpl>() }
    single { ModelRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get())) }
    single<ModelRepository>(named("local_backend")) { get<ModelRepositoryImpl>() }
    single<ModelRepository> { get<ModelRepositoryImpl>() }
    single {
        AssistantRepositoryImpl(
            assistantDao = get(),
            configDao = get(),
            db = get(),
            attachments = get(named("local_backend")),
            imageCleaner = get(),
        )
    }
    single<AssistantRepository>(named("local_backend")) { get<AssistantRepositoryImpl>() }
    single<AssistantRepository> { get<AssistantRepositoryImpl>() }
    single { ConfigRepositoryImpl(get(), RoomTransactionRunner(get())) }
    single<ConfigRepository>(named("local_backend")) { get<ConfigRepositoryImpl>() }
    single<ConfigRepository> { get<ConfigRepositoryImpl>() }
    single<SessionPermissionStore> { SessionPermissionStoreImpl(get()) }
    single { UsageLedgerRecorder(get(), get(), get(), get(), get()) }
    single {
        SessionRepositoryImpl(
            sessionDao = get(),
            configDao = get(),
            attachments = get(named("local_backend")),
            tx = RoomTransactionRunner(get()),
            usageRecorder = get(),
        )
    }
    single<SessionRepository>(named("local_backend")) { get<SessionRepositoryImpl>() }
    single<SessionRepository> { get<SessionRepositoryImpl>() }
    single { SessionConfigAccess(get(), get()) }
    single { SessionForker(get(), get(), get(), get(), RoomTransactionRunner(get())) }
    single<SessionForkRepository>(named("local_backend")) { get<SessionForker>() }
    single<SessionForkRepository> { get<SessionForker>() }
    single { MessagePartBlobStore(File(paths().filesDir, MessagePartBlobStore.DIR_NAME)) }
    single {
        MessageRepositoryImpl(
            messageDao = get(),
            messagePartDao = get(),
            attachments = get(named("local_backend")),
            sweepSubagentOrphans = { get<SessionRepository>(named("local_backend")).sweepOrphanChildren() },
            tx = RoomTransactionRunner(get()),
            media = get(named("local_backend")),
            usageRecorder = get(),
            blobStore = get(),
        )
    }
    single<MessageRepository>(named("local_backend")) { get<MessageRepositoryImpl>() }
    single<MessageRepository> { get<MessageRepositoryImpl>() }
    single<RunTerminalRepository> { RunTerminalRepositoryImpl(get(), get(), get()) }
    single { StorageStatsRepositoryImpl(get(), get(), get(named("local_backend"))) }
    single<StorageStatsRepository>(named("local_backend")) { get<StorageStatsRepositoryImpl>() }
    single<StorageStatsRepository> { get<StorageStatsRepositoryImpl>() }
    single {
        val koin = getKoin()
        val media = get<MediaRepository>(named("local_backend"))
        StorageCleanerRepositoryImpl(
            filesDir = paths().filesDir,
            sessionDao = get(),
            assistantDao = get(),
            messagePartDao = get(),
            memory = getOrNull(named("local_backend")) ?: get(),
            imageCleaner = get(),
            agentConfigDao = get(),
            isOwnedGalleryImage = { media.ownsLocalImage(it) },
            liveWorkEnvIdsProvider = {
                val wsRepo = koin.getOrNull<com.mine.mio.core.domain.repository.WorkspaceRepository>(named("local_backend"))
                    ?: koin.getOrNull<com.mine.mio.core.domain.repository.WorkspaceRepository>()
                val envRepo = koin.getOrNull<WorkEnvRepository>(named("local_backend"))
                    ?: koin.getOrNull<WorkEnvRepository>()
                buildSet {
                    wsRepo?.workspaces?.first().orEmpty().forEach { add(it.id) }
                    envRepo?.workEnvs?.first().orEmpty().forEach { add(it.id) }
                }
            },
        )
    }
    single<StorageCleanerRepository>(named("local_backend")) { get<StorageCleanerRepositoryImpl>() }
    single<StorageCleanerRepository> { get<StorageCleanerRepositoryImpl>() }
    single { UsageStatsRepositoryImpl(get(), get(), get(), get(), get(), get()) }
    single<UsageStatsRepository>(named("local_backend")) { get<UsageStatsRepositoryImpl>() }
    single<UsageStatsRepository> { get<UsageStatsRepositoryImpl>() }
    single { McpServerRepositoryImpl(get()) }
    single<McpServerRepository>(named("local_backend")) { get<McpServerRepositoryImpl>() }
    single<McpServerRepository> { get<McpServerRepositoryImpl>() }
    single<AdvancedImageProfileRepository>(named("local_backend")) {
        val p = paths()
        AdvancedImageProfiles(
            dao = get(),
            keys = imageProfileKeys(p),
            graphs = ComfyWorkflowStore(p.filesDir.resolve("comfy-workflows/image")),
        )
    }
    single<AdvancedImageProfileRepository> { get<AdvancedImageProfileRepository>(named("local_backend")) }
    single<ComfyImageJobs>(named("local_backend")) {
        ComfyImageJobsImpl(
            root = paths().filesDir.resolve("comfy-image-jobs"),
            profiles = get(named("local_backend")),
            client = get(),
            media = get(named("local_backend")),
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
            get(), get(named("local_backend")), get(), get(),
            graphs = ComfyWorkflowStore(paths().filesDir.resolve("comfy-workflows/video")),
        )
    }
    single<VideoGenerationService>(named("local_backend")) { get<VideoTasks>() }
    single<VideoGenerationService> { get<VideoTasks>() }
    single<VideoProfileRepository>(named("local_backend")) {
        val p = paths()
        VideoProfiles(
            dao = get(),
            keys = videoProfileKeys(p),
            graphs = ComfyWorkflowStore(p.filesDir.resolve("comfy-workflows/video")),
        )
    }
    single<VideoProfileRepository> { get<VideoProfileRepository>(named("local_backend")) }
    single { ToolDescriptionRepositoryImpl(get()) }
    single<ToolDescriptionRepository>(named("local_backend")) { get<ToolDescriptionRepositoryImpl>() }
    single<ToolDescriptionRepository> { get<ToolDescriptionRepositoryImpl>() }
    single { WebSearchSettingsRepositoryImpl(get()) }
    single<WebSearchSettingsRepository>(named("local_backend")) { get<WebSearchSettingsRepositoryImpl>() }
    single<WebSearchSettingsRepository> { get<WebSearchSettingsRepositoryImpl>() }
    single { ToolSettingsRepositoryImpl(get(), get()) }
    single<ToolSettingsRepository>(named("local_backend")) { get<ToolSettingsRepositoryImpl>() }
    single<ToolSettingsRepository> { get<ToolSettingsRepositoryImpl>() }
    single { PresetRepositoryImpl(get(), get()) }
    single<PresetRepository>(named("local_backend")) { get<PresetRepositoryImpl>() }
    single<PresetRepository> { get<PresetRepositoryImpl>() }
    single { RegexRepositoryImpl(get(), get()) }
    single<RegexRepository>(named("local_backend")) { get<RegexRepositoryImpl>() }
    single<RegexRepository> { get<RegexRepositoryImpl>() }
    single { RegexGroupRepositoryImpl(get()) }
    single<RegexGroupRepository>(named("local_backend")) { get<RegexGroupRepositoryImpl>() }
    single<RegexGroupRepository> { get<RegexGroupRepositoryImpl>() }
    single<VoiceProfilesRepository>(named("local_backend")) {
        VoiceProfilesRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get()))
    }
    single<VoiceProfilesRepository> { get<VoiceProfilesRepository>(named("local_backend")) }
    single { FileSessionLogSource(File(paths().filesDir, "session-log")) }
    single<SessionLogSource>(named("local_backend")) { get<FileSessionLogSource>() }
    single<SessionLogSource> { get<FileSessionLogSource>() }
    single<HistoryMessages> { RoomHistoryMessages(get()) }
    single { SessionHistoryQuery(get(), get(), get(), get(), get()) }
    single<SessionQuery> {
        SessionQueryImpl(
            partDao = get(),
            sessionRepo = get(named("local_backend")),
            logSource = get(named("local_backend")),
        )
    }
    single<TransactionRunner> { RoomTransactionRunner(get()) }
    single { AutomationRepositoryImpl(get(), get(), get(), get(), get(), get(), get()) }
    single<AutomationRepository>(named("local_backend")) { get<AutomationRepositoryImpl>() }
    single<AutomationRepository> { get<AutomationRepositoryImpl>() }
    single<AutomationDeliveryLedger> { get<AutomationRepositoryImpl>() }
    single<DaylightRepository> {
        DaylightRepositoryImpl(
            locationSource = locationSource(),
            cacheStore = DaylightCacheStore(File(paths().cacheDir, "daylight_cache.json")),
        )
    }
}
