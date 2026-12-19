package com.mine.mio.server

import android.content.Context
import android.os.Process
import com.mine.mio.core.domain.remote.LocalNodeServerController
import com.mine.mio.core.domain.remote.LocalNodeServerState
import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.infra.DaemonWatchdogScheduler
import com.mine.mio.infra.MioDaemonService
import com.mine.mio.platform.rustcore.AndroidRustHostBridge
import com.mine.mio.platform.rustcore.MioRustNative
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Android 单进程主进程 Rust 内核与局域网服务控制器（纯 Rust 单核）：
 * - 主进程直嵌 Rust 内核（`libmio_ffi.so`）：原生无障碍、截屏、Shizuku、WebView 浏览器与特权档位 100% 同进程直通；
 * - 平时监听 `127.0.0.1:0`（随机空闲端口），开启「允许局域网连接」时在同进程内热切换为 `0.0.0.0:<port>` + `MioDaemonService` 前台保活，
 *   无需重启整个 App，也无需跨进程代理。
 */
internal class LocalNodeServerControllerImpl(
    private val context: Context,
    private val configStore: LocalNodeServerConfigStore,
    private val router: BackendRouter,
    private val rustRuntime: RustEmbeddedRuntime,
    private val rustBridgeProvider: () -> AndroidRustHostBridge,
) : LocalNodeServerController {

    private val mutex = Mutex()
    private val _state = MutableStateFlow(buildState(configStore.readOrInit(), starting = false))
    override val state: StateFlow<LocalNodeServerState> = _state.asStateFlow()

    /**
     * 启动主进程本机 Rust 内核（由 `MioApp.onCreate()` 或后台自启接收器调用，幂等）。
     * 历史配置若曾勾选过旧 `:mio_server`（`mode == SERVER`），自动平滑收口回单进程并保留端口与局域网配置。
     */
    suspend fun bootstrapOnAppStart() = mutex.withLock {
        var cfg = withContext(Dispatchers.IO) { configStore.readOrInit() }
        if (cfg.mode.isServer) {
            cfg = withContext(Dispatchers.IO) { configStore.updateMode(NodeRuntimeMode.EMBEDDED) }
        }
        if (MioRustNative.isAvailable()) {
            if (rustRuntime.isRunning) {
                syncLanKeepAlive(cfg)
                _state.value = buildState(cfg, starting = false, runningOverride = true)
                return@withLock
            }
            startAndConnectEmbeddedRust(cfg)
            return@withLock
        }
        val err = IllegalStateException(
            "当前安装包未包含可用的 Rust 内核动态库${MioRustNative.lastLoadError()?.message?.let { "：$it" }.orEmpty()}",
        )
        MineLog.e(TAG, err.message.orEmpty(), err)
        router.failLoopbackBootstrap(err)
        _state.value = buildState(cfg, starting = false, runningOverride = false, errorOverride = err.message)
    }

    override suspend fun updateConfig(port: Int, exposeLan: Boolean): Result<LocalNodeServerState> = mutex.withLock {
        try {
            val prev = withContext(Dispatchers.IO) { configStore.readOrInit() }
            val updated = withContext(Dispatchers.IO) { configStore.updateNetwork(port, exposeLan) }
            if (!MioRustNative.isAvailable()) {
                val snap = buildState(updated, starting = false)
                _state.value = snap
                return@withLock Result.success(snap)
            }
            val reloaded = reloadEmbeddedRustLocked(updated)
            if (reloaded.isFailure) {
                val err = reloaded.exceptionOrNull() ?: IllegalStateException("本机服务重载失败")
                if (err is CancellationException) throw err
                MineLog.w(TAG, "局域网/端口重载失败（port=${updated.port}, lan=${updated.exposeLan}），回滚至先前可用配置", err)
                val rolled = withContext(Dispatchers.IO) { configStore.updateNetwork(prev.port, prev.exposeLan) }
                val recover = startAndConnectEmbeddedRust(rolled, timeoutMs = RELOAD_WAIT_TIMEOUT_MS)
                if (recover.isFailure && rolled.exposeLan) {
                    val safeLocal = withContext(Dispatchers.IO) { configStore.updateNetwork(rolled.port, false) }
                    startAndConnectEmbeddedRust(safeLocal, timeoutMs = RELOAD_WAIT_TIMEOUT_MS)
                }
                return@withLock Result.failure(err)
            }
            Result.success(_state.value)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override suspend fun rotateToken(): Result<LocalNodeServerState> = mutex.withLock {
        try {
            val updated = withContext(Dispatchers.IO) { configStore.rotateToken() }
            if (!MioRustNative.isAvailable()) {
                val snap = buildState(updated, starting = false)
                _state.value = snap
                return@withLock Result.success(snap)
            }
            reloadEmbeddedRustLocked(updated).getOrThrow()
            Result.success(_state.value)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override suspend fun refreshStatus() {
        val cfg = withContext(Dispatchers.IO) { configStore.readOrInit() }
        val reachable = if (rustRuntime.isRunning) {
            val info = rustRuntime.currentInfo
            if (info != null && info.baseUrl.isNotBlank()) {
                router.probe(
                    ServerNodeProfile(
                        id = LOCAL_NODE_ID,
                        name = info.nodeName.ifBlank { cfg.nodeName },
                        baseUrl = info.baseUrl,
                        token = info.token,
                    ),
                ).isSuccess
            } else {
                false
            }
        } else {
            false
        }
        _state.value = buildState(cfg, starting = false, runningOverride = reachable)
    }

    private suspend fun reloadEmbeddedRustLocked(cfg: ResolvedLocalServerConfig): Result<Unit> {
        _state.value = buildState(cfg, starting = true, errorOverride = null)
        if (router.nodeStore.activeNodeId.value == LOCAL_NODE_ID || router.state.value.profile.isLocal) {
            router.primeLoopbackServer(cfg.toLoopbackProfile())
        }
        if (rustRuntime.isRunning) {
            withContext(Dispatchers.IO) { rustRuntime.stop() }
        }
        return startAndConnectEmbeddedRust(cfg, timeoutMs = RELOAD_WAIT_TIMEOUT_MS)
    }

    private suspend fun startAndConnectEmbeddedRust(
        cfg: ResolvedLocalServerConfig,
        timeoutMs: Long = STARTUP_WAIT_TIMEOUT_MS,
    ): Result<Unit> {
        _state.value = buildState(cfg, starting = true, errorOverride = null)
        val databasesDir = context.getDatabasePath(MAIN_DB_NAME).parentFile
            ?: File(context.filesDir.parentFile, "databases")
        val bindHost = if (cfg.exposeLan) "0.0.0.0" else "127.0.0.1"
        val bindPort = if (cfg.exposeLan) cfg.port else 0
        val started = withContext(Dispatchers.IO) {
            rustRuntime.start(
                dataDir = context.filesDir,
                databasesDir = databasesDir,
                nodeName = cfg.nodeName,
                explicitToken = cfg.token,
                host = bindHost,
                port = bindPort,
                bridge = rustBridgeProvider(),
            )
        }
        val connected = started.fold(
            onSuccess = { info ->
                syncLanKeepAlive(cfg)
                val profile = ServerNodeProfile(
                    id = LOCAL_NODE_ID,
                    name = info.nodeName.ifBlank { cfg.nodeName },
                    baseUrl = info.baseUrl,
                    token = info.token,
                    lastNodeId = info.nodeId,
                )
                awaitAndConnectLoopback(profile, timeoutMs = timeoutMs)
            },
            onFailure = { err ->
                MineLog.e(TAG, "主进程 Rust 内核启动失败：${err.message}", err)
                Result.failure(err)
            },
        ).onFailure { err ->
            if (started.isSuccess) {
                MineLog.e(TAG, "主进程 Rust 内核已启动但回环连接失败：${err.message}", err)
            }
            router.failLoopbackBootstrap(err)
        }
        _state.value = buildState(
            cfg = cfg,
            starting = false,
            runningOverride = started.isSuccess && rustRuntime.isRunning,
            errorOverride = connected.exceptionOrNull()?.message,
        )
        return connected
    }

    private fun syncLanKeepAlive(cfg: ResolvedLocalServerConfig) {
        MioDaemonService.reconcile(context)
        if (cfg.exposeLan) {
            DaemonWatchdogScheduler.schedule(context)
        }
    }

    private suspend fun awaitAndConnectLoopback(
        profile: ServerNodeProfile,
        timeoutMs: Long,
    ): Result<Unit> {
        val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
        var lastError: Throwable? = null
        while (System.nanoTime() < deadlineNs) {
            val probe = router.probe(profile)
            val probedInfo = probe.getOrNull()
            if (probedInfo != null) {
                if (router.nodeStore.activeNodeId.value == LOCAL_NODE_ID || router.state.value.profile.isLocal) {
                    val switch = router.connectLoopbackServer(profile, prefetchedInfo = probedInfo)
                    return switch.map { }
                }
                return Result.success(Unit)
            }
            lastError = probe.exceptionOrNull()
            delay(POLL_INTERVAL_MS)
        }
        return Result.failure(lastError ?: IllegalStateException("等待本机 Rust 内核启动超时（${profile.baseUrl}）"))
    }

    private fun buildState(
        cfg: ResolvedLocalServerConfig,
        starting: Boolean,
        runningOverride: Boolean? = null,
        errorOverride: String? = null,
    ): LocalNodeServerState {
        val rustAvailable = MioRustNative.isAvailable()
        val embeddedRustInfo = if (rustAvailable) rustRuntime.currentInfo else null
        val running = runningOverride ?: (rustAvailable && rustRuntime.isRunning)
        val lanUrls = if (rustAvailable && cfg.exposeLan) {
            LocalNodeServerConfigStore.detectLanIpv4Addresses().map { "http://$it:${cfg.port}" }
        } else {
            emptyList()
        }
        val loopbackUrl = embeddedRustInfo?.baseUrl.orEmpty()
        return LocalNodeServerState(
            mode = NodeRuntimeMode.EMBEDDED,
            rustEngineAvailable = rustAvailable,
            running = running,
            starting = starting,
            port = cfg.port,
            exposeLan = cfg.exposeLan,
            nodeId = cfg.nodeId,
            nodeName = cfg.nodeName,
            token = cfg.token,
            loopbackUrl = loopbackUrl,
            lanUrls = lanUrls,
            processPid = if (running) Process.myPid() else null,
            lastError = errorOverride,
        )
    }

    companion object {
        private const val TAG = "LocalNodeServerCtrl"
        private const val MAIN_DB_NAME = "mio.db"
        private const val STARTUP_WAIT_TIMEOUT_MS = 20_000L
        private const val RELOAD_WAIT_TIMEOUT_MS = 10_000L
        private const val POLL_INTERVAL_MS = 180L
    }
}
