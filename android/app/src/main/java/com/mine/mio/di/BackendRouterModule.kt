package com.mine.mio.di

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.remote.LocalNodeServerController
import com.mine.mio.core.domain.remote.NodeCacheRegistry
import com.mine.mio.core.domain.remote.NodeStorageLayout
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.ServerNodeStore
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.platform.rustcore.AndroidRustHostBridge
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import com.mine.mio.server.LocalNodeServerConfigStore
import com.mine.mio.server.LocalNodeServerControllerImpl
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

// 单总插座热切换装配（Rust 单核架构）：将全部节点归属端口统一投影至 `BackendRouter.socket`；
// 客户端外观与交互偏好永留本机，仅用户资料随节点热切。
internal val backendRouterModule = module {
    includes(mioClientPortBindingsModule())

    single {
        val api = get<com.mine.mio.core.domain.api.MioApi>()
        com.mine.mio.core.domain.voice.SpeechService(
            tts = api.media.tts,
            asr = api.media.asr,
            cache = SpeechSoundCacheImpl(androidContext().cacheDir),
        )
    }

    single<SettingsRepository> { ClientSwitchableSettingsRepository(get(named("local_backend")), get()) }

    single {
        val ctx = androidContext()
        NodeStorageLayout(cacheRoot = ctx.cacheDir, filesRoot = ctx.filesDir)
    }
    single { NodeCacheRegistry() }

    single<ServerNodeStore> {
        val dir = androidContext().noBackupFilesDir
        EncryptedFileServerNodeStore(File(dir, "server_nodes.json"), get())
    }
    single {
        val ctx = androidContext()
        LocalNodeServerConfigStore(
            configFile = LocalNodeServerConfigStore.configFile(ctx),
            cipher = get(),
        )
    }
    single {
        val koin = getKoin()
        val localClientLazy = lazy<com.mine.mio.core.remote.MioClient> {
            error("JVM 本地内核已退役：Android 端仅通过嵌入式 Rust 内核（libmio_ffi.so）或远端节点运行")
        }
        BackendRouter(
            localClientLazy = localClientLazy,
            nodeStore = get(),
            cacheRoot = androidContext().cacheDir,
            httpClientProvider = { koin.get<OkHttpClient>() },
            onBackendSwitched = { next ->
                val active = koin.get<BackendRouter>().current
                val fallbackAssistant = runSuspendCatching { active.chat.assistants.assistantsNow().firstOrNull()?.id.orEmpty() }
                    .getOrDefault("")
                koin.get<ChatSelection>().reloadFrom(
                    snapshot = active.chat.selection.startupSnapshot(),
                    fallbackAssistantId = fallbackAssistant,
                    nodeId = next.profile.id,
                )
            },
            loopbackServerProfileProvider = {
                val cfg = koin.get<LocalNodeServerConfigStore>().readOrInit()
                val rt = koin.get<RustEmbeddedRuntime>()
                val info = rt.currentInfo
                if (rt.isRunning && info != null && info.baseUrl.isNotBlank()) {
                    ServerNodeProfile(
                        id = LOCAL_NODE_ID,
                        name = info.nodeName.ifBlank { cfg.nodeName },
                        baseUrl = info.baseUrl,
                        token = info.token,
                        lastNodeId = info.nodeId,
                    )
                } else {
                    cfg.toLoopbackProfile()
                }
            },
            nodeCacheRegistry = get(),
        )
    }
    single<ServerNodesController> { ServerNodesControllerImpl(get(), get(), get()) }
    single {
        val ctx = androidContext()
        val koin = getKoin()
        LocalNodeServerControllerImpl(
            context = ctx,
            configStore = get(),
            router = get(),
            rustRuntime = get(),
            rustBridgeProvider = { koin.get<AndroidRustHostBridge>() },
        )
    }
    single<LocalNodeServerController> { get<LocalNodeServerControllerImpl>() }
}

@OptIn(ExperimentalCoroutinesApi::class)
private class ClientSwitchableSettingsRepository(
    private val local: SettingsRepository,
    private val router: BackendRouter,
) : SettingsRepository by local {
    override val userProfile: Flow<UserProfile> =
        router.activeClient.flatMapLatest { client ->
            client.system.userProfile.userProfile
                .onStart { emit(client.system.userProfile.userProfileSnapshot()) }
        }

    override fun userProfileSnapshot(): UserProfile = router.current.system.userProfile.userProfileSnapshot()
    override suspend fun setProfileName(name: String) = router.current.system.userProfile.setProfileName(name)
    override suspend fun setProfileAvatar(avatar: String) = router.current.system.userProfile.setProfileAvatar(avatar)
    override suspend fun setProfilePersona(persona: String) = router.current.system.userProfile.setProfilePersona(persona)

    override val nodeBackground: Flow<com.mine.mio.core.model.NodeBackground> =
        router.activeClient.flatMapLatest { client ->
            client.system.nodeBackground.nodeBackground
                .onStart { emit(client.system.nodeBackground.nodeBackgroundSnapshot()) }
        }

    override fun nodeBackgroundSnapshot(): com.mine.mio.core.model.NodeBackground =
        router.current.system.nodeBackground.nodeBackgroundSnapshot()

    override suspend fun updateNodeBackground(
        mode: String?,
        solidColor: String?,
        gradientId: String?,
        imageOpacity: Float?,
        showOnLockScreen: Boolean?,
    ) = router.current.system.nodeBackground.updateNodeBackground(
        mode = mode,
        solidColor = solidColor,
        gradientId = gradientId,
        imageOpacity = imageOpacity,
        showOnLockScreen = showOnLockScreen,
    )

    override suspend fun uploadNodeBackgroundImage(
        slot: com.mine.mio.core.model.NodeBackgroundSlot,
        localFilePath: String,
    ) = router.current.system.nodeBackground.uploadNodeBackgroundImage(slot, localFilePath)

    override suspend fun deleteNodeBackgroundImage(slot: com.mine.mio.core.model.NodeBackgroundSlot) =
        router.current.system.nodeBackground.deleteNodeBackgroundImage(slot)
}
