package com.mine.mio.server

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.mine.mio.core.backup.BackupPaths
import com.mine.mio.core.domain.remote.LocalNodeServerController
import com.mine.mio.core.domain.remote.LocalNodeServerState
import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.feature.datamanage.RestartActivity
import com.mine.mio.infra.DaemonWatchdogScheduler
import com.mine.mio.infra.MioDaemonService
import com.mine.mio.platform.rustcore.AndroidRustHostBridge
import com.mine.mio.platform.rustcore.MioRustNative
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import java.io.File
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Android 单进程主进程内核与局域网服务控制器（已收口下线独立 `:mio_server` 子进程）：
 * - 默认运行「主进程直嵌 Rust（`libmio_ffi.so`）」：原生无障碍、截屏、Shizuku、WebView 浏览器与特权档位 100% 同进程直通；
 * - 平时监听 `127.0.0.1:0`（随机空闲端口），开启「允许局域网连接」时在同进程内热切换为 `0.0.0.0:<port>` + `MioDaemonService` 前台保活，
 *   无需重启整个 App，也无需跨进程代理；
 * - 仍保留 `JVM ↔ Rust` 引擎切换能力（切核时先优雅关闭旧引擎刷盘 SQLite WAL，再经 `:restart` 跳板洁净重启）。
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
        if (cfg.useRustEngine && MioRustNative.isAvailable()) {
            if (rustRuntime.isRunning) {
                syncLanKeepAlive(cfg)
                _state.value = buildState(cfg, starting = false, runningOverride = true)
                return@withLock
            }
            startAndConnectEmbeddedRust(cfg)
            return@withLock
        }
        _state.value = buildState(cfg, starting = false)
    }

    /**
     * 兼容历史接口：单进程收口后直接映射到本机局域网开放热切换（零 `:mio_server` 进程与 App 重启）。
     */
    override suspend fun setServerModeEnabled(enabled: Boolean): Result<LocalNodeServerState> {
        val current = withContext(Dispatchers.IO) { configStore.readOrInit() }
        return updateConfig(port = current.port, exposeLan = enabled)
    }

    override suspend fun setRustEngineEnabled(enabled: Boolean): Result<LocalNodeServerState> = mutex.withLock {
        runCatching {
            if (enabled && !MioRustNative.isAvailable()) {
                val reason = MioRustNative.lastLoadError()?.message
                error("当前安装包未包含可用的 Rust 内核动态库${reason?.let { "：$it" }.orEmpty()}")
            }
            val current = withContext(Dispatchers.IO) { configStore.readOrInit() }
            if (current.useRustEngine == enabled) {
                val snap = buildState(current, starting = false)
                _state.value = snap
                return@runCatching snap
            }

            val updated = withContext(Dispatchers.IO) {
                configStore.updateUseRustEngine(enabled).let {
                    if (it.mode.isServer) configStore.updateMode(NodeRuntimeMode.EMBEDDED) else it
                }
            }
            _state.value = buildState(updated, starting = true, errorOverride = null)

            if (rustRuntime.isRunning) {
                withContext(Dispatchers.IO) { rustRuntime.stop() }
            }
            runCatching {
                kotlinx.coroutines.withTimeoutOrNull(1_500L) {
                    org.koin.core.context.GlobalContext.getOrNull()
                        ?.getOrNull<com.mine.mio.core.mobile.VirtualDisplayController>()
                        ?.release()
                }
            }
            MioDaemonService.reconcile(context)

            val next = buildState(updated, starting = true, errorOverride = null)
            _state.value = next
            restartAppProcess()
            next
        }
    }

    override suspend fun updateConfig(port: Int, exposeLan: Boolean): Result<LocalNodeServerState> = mutex.withLock {
        runCatching {
            val prev = withContext(Dispatchers.IO) { configStore.readOrInit() }
            val updated = withContext(Dispatchers.IO) { configStore.updateNetwork(port, exposeLan) }
            if (!updated.useRustEngine || !MioRustNative.isAvailable()) {
                val snap = buildState(updated, starting = false)
                _state.value = snap
                return@runCatching snap
            }
            val reloaded = reloadEmbeddedRustLocked(updated)
            if (reloaded.isFailure) {
                val err = reloaded.exceptionOrNull() ?: IllegalStateException("本机服务重载失败")
                MineLog.w(TAG, "局域网/端口重载失败（port=${updated.port}, lan=${updated.exposeLan}），回滚至先前可用配置", err)
                val rolled = withContext(Dispatchers.IO) { configStore.updateNetwork(prev.port, prev.exposeLan) }
                val recover = startAndConnectEmbeddedRust(rolled, timeoutMs = RELOAD_WAIT_TIMEOUT_MS)
                if (recover.isFailure && rolled.exposeLan) {
                    val safeLocal = withContext(Dispatchers.IO) { configStore.updateNetwork(rolled.port, false) }
                    startAndConnectEmbeddedRust(safeLocal, timeoutMs = RELOAD_WAIT_TIMEOUT_MS)
                }
                throw err
            }
            _state.value
        }
    }

    override suspend fun rotateToken(): Result<LocalNodeServerState> = mutex.withLock {
        runCatching {
            val updated = withContext(Dispatchers.IO) { configStore.rotateToken() }
            if (!updated.useRustEngine || !MioRustNative.isAvailable()) {
                val snap = buildState(updated, starting = false)
                _state.value = snap
                return@runCatching snap
            }
            reloadEmbeddedRustLocked(updated).getOrThrow()
            _state.value
        }
    }

    override suspend fun refreshStatus() {
        val cfg = withContext(Dispatchers.IO) { configStore.readOrInit() }
        val reachable = if (cfg.useRustEngine && rustRuntime.isRunning) {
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
        val databasesDir = context.getDatabasePath(BackupPaths.MAIN_DB).parentFile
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
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastError: Throwable? = null
        while (System.currentTimeMillis() < deadline) {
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
        val effectiveRust = cfg.useRustEngine && rustAvailable
        val embeddedRustInfo = if (effectiveRust) rustRuntime.currentInfo else null
        val running = runningOverride ?: (effectiveRust && rustRuntime.isRunning)
        val lanUrls = if (effectiveRust && cfg.exposeLan) {
            LocalNodeServerConfigStore.detectLanIpv4Addresses().map { "http://$it:${cfg.port}" }
        } else {
            emptyList()
        }
        val loopbackUrl = embeddedRustInfo?.baseUrl.orEmpty()
        return LocalNodeServerState(
            mode = NodeRuntimeMode.EMBEDDED,
            useRustEngine = effectiveRust,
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

    private fun restartAppProcess() {
        val intent = Intent(context, RestartActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(RestartActivity.EXTRA_OLD_PID, Process.myPid())
        }
        runCatching { context.startActivity(intent) }
        Handler(Looper.getMainLooper()).postDelayed({ exitProcess(0) }, 450L)
    }

    companion object {
        private const val TAG = "LocalNodeServerCtrl"
        private const val STARTUP_WAIT_TIMEOUT_MS = 20_000L
        private const val RELOAD_WAIT_TIMEOUT_MS = 10_000L
        private const val POLL_INTERVAL_MS = 180L
    }
}
