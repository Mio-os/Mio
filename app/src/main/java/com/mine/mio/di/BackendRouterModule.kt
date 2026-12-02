package com.mine.mio.di

import com.mine.mio.core.assembly.embeddedMioClientFromKoin
import com.mine.mio.core.assembly.mioClientPortBindingsModule
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.remote.LocalNodeServerController
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.ServerNodeStore
import com.mine.mio.server.LocalNodeServerConfigStore
import com.mine.mio.server.LocalNodeServerControllerImpl
import java.io.File
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

// 单总插座热切换装配：须在 appModule + repositoryModule 之后加载，
// 将全部 71 个节点归属端口统一投影至 `BackendRouter.socket`（默认命中本机嵌入式插销，零破坏本机库）。
internal val backendRouterModule = module {
    includes(mioClientPortBindingsModule(localQualifier = named("local_backend"), bindClientSettings = true))

    single<ServerNodeStore> {
        val dir = androidContext().noBackupFilesDir
        EncryptedFileServerNodeStore(File(dir, "server_nodes.json"), get())
    }
    single {
        val ctx = androidContext()
        LocalNodeServerConfigStore(
            configFile = LocalNodeServerConfigStore.configFile(ctx),
            statusFile = LocalNodeServerConfigStore.statusFile(ctx),
            cipher = get(),
        )
    }
    single {
        val koin = getKoin()
        val localClientLazy = lazy { embeddedMioClientFromKoin(koin, localQualifier = named("local_backend")) }
        BackendRouter(
            localClientLazy = localClientLazy,
            nodeStore = get(),
            cacheRoot = androidContext().cacheDir,
            httpClientProvider = { koin.get<OkHttpClient>() },
            onBackendSwitched = {
                val active = koin.get<BackendRouter>().current
                val fallbackAssistant = runCatching { active.chat.assistants.assistantsNow().firstOrNull()?.id.orEmpty() }
                    .getOrDefault("")
                koin.get<ChatSelection>().reloadFrom(active.chat.selection.startupSnapshot(), fallbackAssistant)
            },
            loopbackServerProfileProvider = {
                val cfg = koin.get<LocalNodeServerConfigStore>().readOrInit()
                if (cfg.mode.isServer) cfg.toLoopbackProfile() else null
            },
        )
    }
    single<ServerNodesController> { ServerNodesControllerImpl(get()) }
    single {
        val ctx = androidContext()
        LocalNodeServerControllerImpl(ctx, get(), get())
    }
    single<LocalNodeServerController> { get<LocalNodeServerControllerImpl>() }
}
