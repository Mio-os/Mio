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
import com.mine.mio.core.domain.attachment.LocalPathSecurity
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

private val LOCAL_BACKEND = named("local_backend")

private inline fun <reified I : Any, reified Impl : I> Module.exposeLocal() {
    single<I>(LOCAL_BACKEND) { get<Impl>() }
    single<I> { get<Impl>() }
}

private inline fun <reified I : Any> Module.exposeLocalFactory(noinline factory: Scope.() -> I) {
    single<I>(LOCAL_BACKEND) { factory() }
    single<I> { get<I>(LOCAL_BACKEND) }
}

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
        LocalFileAesKeyCipher(
            keyFile = File(p.noBackupDir, "keys/provider-api.key"),
            fallbackFiles = listOf(File(p.noBackupDir, "api_key.key")),
        )
    },
    imageProfileKeys: Scope.(RepositoryPaths) -> ImageProfileKeys = { p ->
        ImageProfileKeys.fromFile(File(p.noBackupDir, "keys/advanced-image.key"), sharedCipher = getOrNull())
    },
    videoProfileKeys: Scope.(RepositoryPaths) -> VideoProfileKeys = { p ->
        VideoProfileKeys.fromFile(File(p.noBackupDir, "keys/video-profile.key"), sharedCipher = getOrNull())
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
            providers = get(LOCAL_BACKEND),
            models = get(LOCAL_BACKEND),
            contentReader = mediaContentReader(),
            boundsDecoder = imageBoundsDecoder(),
        )
    }
    exposeLocal<MediaRepository, MediaRepositoryImpl>()

    // 服务端默认选中指针（落盘 mio.db server_setting；Android 客户端由 clientPrefsModule 覆盖为 DataStore+StartupMirror）
    single { ServerSelectionStoreImpl(get()) }
    exposeLocal<SelectionStore, ServerSelectionStoreImpl>()

    // 附件文件仓库
    single { AttachmentRepositoryImpl(paths().filesDir, get(), get(LOCAL_BACKEND)) }
    exposeLocal<AttachmentRepository, AttachmentRepositoryImpl>()
    single {
        val p = paths()
        val koin = getKoin()
        val partDao = get<MessagePartDao>()
        NodeFileRepositoryImpl(
            filesDir = p.filesDir,
            allowedRootsProvider = {
                val wsRepo = koin.getOrNull<com.mine.mio.core.domain.repository.WorkspaceRepository>(LOCAL_BACKEND)
                    ?: koin.getOrNull<com.mine.mio.core.domain.repository.WorkspaceRepository>()
                val envRepo = koin.getOrNull<WorkEnvRepository>(LOCAL_BACKEND)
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
            registeredPathChecker = { realTarget ->
                partDao.loadAllAttachmentPaths(listOf(MessagePartType.DELIVERABLE, MessagePartType.DOCUMENT)).any { raw ->
                    val file = LocalPathSecurity.parseSafeLocalFile(raw)
                    file != null && runCatching { file.toPath().toRealPath().toString() == realTarget }.getOrDefault(false)
                }
            },
        )
    }
    exposeLocal<NodeFileRepository, NodeFileRepositoryImpl>()
    // 硬连接私密图片实时清理器（avatars/backgrounds）与服务端节点用户档案仓库（落盘 mio.db server_setting）
    single {
        val koin = getKoin()
        PrivateImageCleaner(
            filesDir = paths().filesDir,
            assistantDao = get(),
            userAvatarProvider = {
                koin.getOrNull<UserProfileRepository>(LOCAL_BACKEND)?.userProfileSnapshot()?.avatar.orEmpty()
            },
            backgroundPathsProvider = referencedBackgrounds(),
        )
    }
    single { ServerUserProfileRepositoryImpl(get(), get(), initialUserProfile(), onUserProfileChanged()) }
    exposeLocal<UserProfileRepository, ServerUserProfileRepositoryImpl>()
    single { ProviderRepositoryImpl(get(), get(), RoomTransactionRunner(get()), get()) }
    exposeLocal<ProviderRepository, ProviderRepositoryImpl>()
    single { ModelRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get())) }
    exposeLocal<ModelRepository, ModelRepositoryImpl>()
    single {
        AssistantRepositoryImpl(
            assistantDao = get(),
            configDao = get(),
            db = get(),
            attachments = get(LOCAL_BACKEND),
            imageCleaner = get(),
        )
    }
    exposeLocal<AssistantRepository, AssistantRepositoryImpl>()
    single { ConfigRepositoryImpl(get(), RoomTransactionRunner(get())) }
    exposeLocal<ConfigRepository, ConfigRepositoryImpl>()
    single<SessionPermissionStore> { SessionPermissionStoreImpl(get()) }
    single { UsageLedgerRecorder(get(), get(), get(), get(), get()) }
    single {
        SessionRepositoryImpl(
            sessionDao = get(),
            configDao = get(),
            attachments = get(LOCAL_BACKEND),
            tx = RoomTransactionRunner(get()),
            usageRecorder = get(),
        )
    }
    exposeLocal<SessionRepository, SessionRepositoryImpl>()
    single { SessionConfigAccess(get(), get(), getOrNull()) }
    single { SessionForker(get(), get(), get(), get(), RoomTransactionRunner(get())) }
    exposeLocal<SessionForkRepository, SessionForker>()
    single { MessagePartBlobStore(File(paths().filesDir, MessagePartBlobStore.DIR_NAME)) }
    single {
        MessageRepositoryImpl(
            messageDao = get(),
            messagePartDao = get(),
            attachments = get(LOCAL_BACKEND),
            sweepSubagentOrphans = { get<SessionRepository>(LOCAL_BACKEND).sweepOrphanChildren() },
            tx = RoomTransactionRunner(get()),
            media = get(LOCAL_BACKEND),
            usageRecorder = get(),
            blobStore = get(),
        )
    }
    exposeLocal<MessageRepository, MessageRepositoryImpl>()
    single<RunTerminalRepository> { RunTerminalRepositoryImpl(get(), get(), get()) }
    single { StorageStatsRepositoryImpl(get(), get(), get(LOCAL_BACKEND)) }
    exposeLocal<StorageStatsRepository, StorageStatsRepositoryImpl>()
    single {
        val koin = getKoin()
        val media = get<MediaRepository>(LOCAL_BACKEND)
        StorageCleanerRepositoryImpl(
            filesDir = paths().filesDir,
            sessionDao = get(),
            assistantDao = get(),
            messagePartDao = get(),
            memory = getOrNull(LOCAL_BACKEND) ?: get(),
            imageCleaner = get(),
            agentConfigDao = get(),
            isOwnedGalleryImage = { media.ownsLocalImage(it) },
            liveWorkEnvIdsProvider = {
                val wsRepo = koin.getOrNull<com.mine.mio.core.domain.repository.WorkspaceRepository>(LOCAL_BACKEND)
                    ?: koin.getOrNull<com.mine.mio.core.domain.repository.WorkspaceRepository>()
                val envRepo = koin.getOrNull<WorkEnvRepository>(LOCAL_BACKEND)
                    ?: koin.getOrNull<WorkEnvRepository>()
                buildSet {
                    wsRepo?.workspaces?.first().orEmpty().forEach { add(it.id) }
                    envRepo?.workEnvs?.first().orEmpty().forEach { add(it.id) }
                }
            },
        )
    }
    exposeLocal<StorageCleanerRepository, StorageCleanerRepositoryImpl>()
    single { UsageStatsRepositoryImpl(get(), get(), get(), get(), get(), get()) }
    exposeLocal<UsageStatsRepository, UsageStatsRepositoryImpl>()
    single { McpServerRepositoryImpl(get()) }
    exposeLocal<McpServerRepository, McpServerRepositoryImpl>()
    exposeLocalFactory<AdvancedImageProfileRepository> {
        val p = paths()
        AdvancedImageProfiles(
            dao = get(),
            keys = imageProfileKeys(p),
            graphs = ComfyWorkflowStore(p.filesDir.resolve("comfy-workflows/image")),
        )
    }
    exposeLocalFactory<ComfyImageJobs> {
        ComfyImageJobsImpl(
            root = paths().filesDir.resolve("comfy-image-jobs"),
            profiles = get(LOCAL_BACKEND),
            client = get(),
            media = get(LOCAL_BACKEND),
        )
    }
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
            get(), get(LOCAL_BACKEND), get(), get(),
            graphs = ComfyWorkflowStore(paths().filesDir.resolve("comfy-workflows/video")),
        )
    }
    exposeLocal<VideoGenerationService, VideoTasks>()
    exposeLocalFactory<VideoProfileRepository> {
        val p = paths()
        VideoProfiles(
            dao = get(),
            keys = videoProfileKeys(p),
            graphs = ComfyWorkflowStore(p.filesDir.resolve("comfy-workflows/video")),
        )
    }
    single { ToolDescriptionRepositoryImpl(get()) }
    exposeLocal<ToolDescriptionRepository, ToolDescriptionRepositoryImpl>()
    single { WebSearchSettingsRepositoryImpl(get()) }
    exposeLocal<WebSearchSettingsRepository, WebSearchSettingsRepositoryImpl>()
    single { ToolSettingsRepositoryImpl(get(), get()) }
    exposeLocal<ToolSettingsRepository, ToolSettingsRepositoryImpl>()
    single { PresetRepositoryImpl(get(), get()) }
    exposeLocal<PresetRepository, PresetRepositoryImpl>()
    single { RegexRepositoryImpl(get(), get()) }
    exposeLocal<RegexRepository, RegexRepositoryImpl>()
    single { RegexGroupRepositoryImpl(get()) }
    exposeLocal<RegexGroupRepository, RegexGroupRepositoryImpl>()
    exposeLocalFactory<VoiceProfilesRepository> {
        VoiceProfilesRepositoryImpl(get(), get(), get(), RoomTransactionRunner(get()))
    }
    single { FileSessionLogSource(File(paths().filesDir, "session-log")) }
    exposeLocal<SessionLogSource, FileSessionLogSource>()
    single<HistoryMessages> { RoomHistoryMessages(get()) }
    single { SessionHistoryQuery(get(), get(), get(), get(), get()) }
    single<SessionQuery> {
        SessionQueryImpl(
            partDao = get(),
            sessionRepo = get(LOCAL_BACKEND),
            logSource = get(LOCAL_BACKEND),
        )
    }
    single<TransactionRunner> { RoomTransactionRunner(get()) }
    single { AutomationRepositoryImpl(get(), get(), get(), get(), get(), get(), get()) }
    exposeLocal<AutomationRepository, AutomationRepositoryImpl>()
    single<AutomationDeliveryLedger> { get<AutomationRepositoryImpl>() }
    single<DaylightRepository> {
        DaylightRepositoryImpl(
            locationSource = locationSource(),
            cacheStore = DaylightCacheStore(File(paths().cacheDir, "daylight_cache.json")),
        )
    }
}
