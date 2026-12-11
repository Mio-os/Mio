package com.mine.mio.core.assembly

import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.backup.RestoreReconciler
import com.mine.mio.core.browser.cdp.CdpBrowserProcessManager
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.MioClient
import com.mine.mio.core.remote.RemoteHttpClient
import com.mine.mio.core.runtime.HeadlessBootstrap
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.koin.core.Koin
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication

/**
 * 全平台统一默认服务端能力集（唯一真相，与 Rust `mio-server` 12 项通用能力 + 平台插头能力对齐）：
 * - `ANDROID`：`BROWSER` + `MOBILE` + `DEVICE` + `WORKENV_PROOT` + `LOCAL_AUDIO`
 * - `WINDOWS`：`BROWSER` + `DEVICE`
 * - `LINUX`：`BROWSER`（无头模式，零桌面设备操控）
 */
fun defaultServerCapabilitiesFor(platform: HostPlatform): Set<String> = buildSet {
    add(ServerCapabilities.CORE_CHAT)
    add(ServerCapabilities.WORKENV)
    add(ServerCapabilities.KNOWLEDGE)
    add(ServerCapabilities.MEMORY)
    add(ServerCapabilities.SKILLS)
    add(ServerCapabilities.PLUGINS)
    add(ServerCapabilities.AUTOMATION)
    add(ServerCapabilities.MEDIA)
    add(ServerCapabilities.STATS)
    add(ServerCapabilities.WEB_SEARCH)
    add(ServerCapabilities.VOICE)
    add(ServerCapabilities.CREATION)
    add(ServerCapabilities.OBSERVABILITY_FLOW)
    add(ServerCapabilities.BROWSER)
    when (platform) {
        HostPlatform.ANDROID -> {
            add(ServerCapabilities.MOBILE)
            add(ServerCapabilities.DEVICE)
            add(ServerCapabilities.WORKENV_PROOT)
            add(ServerCapabilities.LOCAL_AUDIO)
        }
        HostPlatform.WINDOWS -> add(ServerCapabilities.DEVICE)
        HostPlatform.LINUX -> Unit
    }
}

/**
 * 枚举本机可用局域网 IPv4 地址（排除回环与 link-local），供桌面 CLI 与移动端展示可直连地址。
 */
fun detectLanIpv4Addresses(): List<String> = runCatching {
    val result = linkedSetOf<String>()
    val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
    while (ifaces.hasMoreElements()) {
        val iface = ifaces.nextElement()
        if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
        val addrs = iface.inetAddresses
        while (addrs.hasMoreElements()) {
            val addr = addrs.nextElement()
            if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                addr.hostAddress?.takeIf { it.isNotBlank() }?.let(result::add)
            }
        }
    }
    result.toList().sorted()
}.getOrDefault(emptyList())

/**
 * 桌面端正交运行时总门面（供 Windows / Linux 客户端零例外复用，支持 `EMBEDDED` 单进程与 `SERVER` 双进程回环）：
 * - [startEmbedded]：本地单进程直连内核（零 HTTP 端口），同时支持热切至任意 Android / Windows / Linux 远端节点；
 * - [connectLoopbackServer]：双进程客户端模式，默认经 `127.0.0.1` 连本机 Server（绝不触碰本地库），可随时热切局域网/公网对等节点并一键回 `127.0.0.1`。
 */
class DesktopNodeRuntime private constructor(
    val platform: HostPlatform,
    val mode: NodeRuntimeMode,
    val router: BackendRouter,
    val nodeStore: DesktopServerNodeStore,
    private val koinApp: KoinApplication?,
    private val dataStoreScope: CoroutineScope?,
) : AutoCloseable {

    val koin: Koin? get() = koinApp?.koin
    val client: MioClient get() = router.socket

    override fun close() {
        runCatching { router.current.takeIf { it.isRemote }?.close() }
        val koin = koinApp?.koin
        if (koin != null) {
            runCatching { koin.get<TimeTriggerEngine>().stop() }
            runCatching { koin.getOrNull<com.mine.mio.core.domain.harness.HarnessContext>()?.dispose() }
            runCatching { (koin.getOrNull<com.mine.mio.core.plugin.PluginJsEngine>() as? AutoCloseable)?.close() }
            runCatching { koin.get<CdpBrowserProcessManager>().close() }
            runCatching { koin.get<MioCoreScopes>().shutdown() }
            closeDesktopDatabases(koin)
        }
        val dsScope = dataStoreScope
        if (dsScope != null) {
            runCatching { runBlocking { dsScope.coroutineContext.job.cancelAndJoin() } }
        }
        runCatching { koinApp?.close() }
    }

    companion object {
        /**
         * 单进程嵌入式模式（`NodeRuntimeMode.EMBEDDED`）：适合 Windows 单进程桌面运行或测试直连。
         */
        suspend fun startEmbedded(config: DesktopNodeConfig): DesktopNodeRuntime {
            val backupPaths = config.ensureDirectories()
            runCatching { RestoreReconciler(backupPaths).reconcile() }
            val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val app = koinApplication {
                modules(mioDesktopNodeModules(config, backupPaths, dataStoreScope))
            }
            try {
                app.koin.get<HeadlessBootstrap>().run(waitForSeeding = true)
                val nodeStore = DesktopServerNodeStore(config.noBackupDir)
                val localClientLazy = lazy { embeddedMioClientFromKoin(app.koin) }
                lateinit var router: BackendRouter
                router = BackendRouter(
                    localClientLazy = localClientLazy,
                    nodeStore = nodeStore,
                    cacheRoot = config.cacheDir,
                    httpClientProvider = { app.koin.get<OkHttpClient>() },
                    onBackendSwitched = {
                        val active = router.current
                        val fallbackAssistant = runCatching { active.chat.assistants.assistantsNow().firstOrNull()?.id.orEmpty() }
                            .getOrDefault("")
                        app.koin.get<ChatSelection>().reloadFrom(active.chat.selection.startupSnapshot(), fallbackAssistant)
                    },
                )
                return DesktopNodeRuntime(
                    platform = config.platform,
                    mode = NodeRuntimeMode.EMBEDDED,
                    router = router,
                    nodeStore = nodeStore,
                    koinApp = app,
                    dataStoreScope = dataStoreScope,
                )
            } catch (t: Throwable) {
                runCatching { app.koin.get<MioCoreScopes>().shutdown() }
                closeDesktopDatabases(app.koin)
                runCatching { dataStoreScope.coroutineContext.job.cancelAndJoin() }
                runCatching { app.close() }
                throw t
            }
        }

        /**
         * 双进程客户端模式（`NodeRuntimeMode.SERVER`）：客户端不打开本地库，默认经 `127.0.0.1` 连本机 Server，
         * 亦可随时切换至局域网/公网 Android / Windows / Linux 对等节点。
         */
        suspend fun connectLoopbackServer(
            platform: HostPlatform,
            clientDataDir: File,
            loopbackProfile: ServerNodeProfile,
            httpClient: OkHttpClient = RemoteHttpClient.defaultClient(),
        ): DesktopNodeRuntime {
            val noBackupDir = File(clientDataDir, "no-backup").apply { mkdirs() }
            val cacheDir = File(clientDataDir, "cache").apply { mkdirs() }
            val nodeStore = DesktopServerNodeStore(noBackupDir)
            val normalizedLoopback = loopbackProfile.copy(id = LOCAL_NODE_ID, name = loopbackProfile.name.ifBlank { "本机 Server" })
            val router = BackendRouter(
                localClientLazy = lazy { error("SERVER 模式下桌面客户端不打开本地内核库") },
                nodeStore = nodeStore,
                cacheRoot = cacheDir,
                httpClientProvider = { httpClient },
                loopbackServerProfileProvider = { normalizedLoopback },
            )
            router.primeLoopbackServer(normalizedLoopback)
            router.connectLoopbackServer(normalizedLoopback).getOrThrow()
            return DesktopNodeRuntime(
                platform = platform,
                mode = NodeRuntimeMode.SERVER,
                router = router,
                nodeStore = nodeStore,
                koinApp = null,
                dataStoreScope = null,
            )
        }

        private fun closeDesktopDatabases(koin: Koin) {
            runCatching { koin.get<MioDatabase>().close() }
            runCatching { koin.get<UsageDatabase>().close() }
            runCatching { koin.get<RuntimeLogDatabase>().close() }
            runCatching { koin.get<MemoryDatabase>().close() }
            runCatching { koin.get<KnowledgeDatabase>().close() }
        }
    }
}
