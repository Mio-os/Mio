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
 * 主 UI 进程的本机内核与 Server 控制器：
 * - 支持 `JVM ↔ Rust` 逻辑内核与 `EMBEDDED ↔ SERVER` 进程形态任意组合，操作完全相同的 `databases/` 与 `files/` 数据；
 * - 切换内核或进程形态时先落盘配置、优雅关闭旧引擎（刷盘 SQLite WAL）再经 `:restart` 跳板洁净重启，
 *   彻底杜绝双引擎并发持有 SQLite 句柄；
 * - 处于 `SERVER` 模式时修改端口 / 局域网暴露 / 轮换令牌直接热重载 `:mio_server` HTTP 端点并自动重连 `127.0.0.1` 回环。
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
     * 启动本机回环引擎（由 `MioApp.onCreate()` 异步调用）：
     * - `SERVER` 模式：拉起独立 `:mio_server` 进程（JVM 或 Rust），等待就绪并连入 `127.0.0.1:<port>`；
     * - `EMBEDDED + Rust` 模式：在主进程拉起同进程 Rust 内核（挂载全 5 大 Android 原生插头，共用同份 `databases/` 与 `files/`），
     *   就绪后立刻把 `BackendRouter` 切至回环连接。
     */
    suspend fun bootstrapOnAppStart() = mutex.withLock {
        val cfg = configStore.readOrInit()
        if (cfg.mode.isServer) {
            _state.value = buildState(cfg, starting = true, errorOverride = null)
            MioServerProcessService.start(context)
            val connected = awaitAndConnectLoopback(cfg.toLoopbackProfile(), timeoutMs = STARTUP_WAIT_TIMEOUT_MS)
            connected.exceptionOrNull()?.let { err ->
                router.failLoopbackBootstrap(err)
            }
            _state.value = buildState(
                cfg = cfg,
                starting = false,
                errorOverride = connected.exceptionOrNull()?.message,
            )
            return@withLock
        }
        if (cfg.useRustEngine && MioRustNative.isAvailable()) {
            _state.value = buildState(cfg, starting = true, errorOverride = null)
            val databasesDir = context.getDatabasePath(BackupPaths.MAIN_DB).parentFile
                ?: File(context.filesDir.parentFile, "databases")
            val started = withContext(Dispatchers.IO) {
                rustRuntime.start(
                    dataDir = context.filesDir,
                    databasesDir = databasesDir,
                    nodeName = cfg.nodeName,
                    explicitToken = cfg.token,
                    host = "127.0.0.1",
                    port = 0,
                    bridge = rustBridgeProvider(),
                )
            }
            val connected = started.fold(
                onSuccess = { info ->
                    val profile = ServerNodeProfile(
                        id = LOCAL_NODE_ID,
                        name = info.nodeName.ifBlank { cfg.nodeName },
                        baseUrl = info.baseUrl,
                        token = info.token,
                        lastNodeId = info.nodeId,
                    )
                    awaitAndConnectLoopback(profile, timeoutMs = STARTUP_WAIT_TIMEOUT_MS)
                },
                onFailure = { err ->
                    MineLog.e(TAG, "同进程 Rust 内核启动失败：${err.message}", err)
                    Result.failure(err)
                },
            ).onFailure { err ->
                if (started.isSuccess) {
                    MineLog.e(TAG, "同进程 Rust 内核已启动但回环连接失败：${err.message}", err)
                }
                router.failLoopbackBootstrap(err)
            }
            _state.value = buildState(
                cfg = cfg,
                starting = false,
                runningOverride = started.isSuccess && rustRuntime.isRunning,
                errorOverride = connected.exceptionOrNull()?.message,
            )
            return@withLock
        }
        _state.value = buildState(cfg, starting = false)
    }

    override suspend fun setServerModeEnabled(enabled: Boolean): Result<LocalNodeServerState> = mutex.withLock {
        runCatching {
            val targetMode = if (enabled) NodeRuntimeMode.SERVER else NodeRuntimeMode.EMBEDDED
            val current = configStore.readOrInit()
            if (current.mode == targetMode) {
                val snap = buildState(current, starting = false)
                _state.value = snap
                return@runCatching snap
            }

            val updated = configStore.updateMode(targetMode)
            _state.value = buildState(updated, starting = true, errorOverride = null)

            if (targetMode.isEmbedded) {
                // 切回单进程前先让 :mio_server 完整落盘并关闭全部 SQLite 库
                MioServerProcessService.stop(context)
                waitUntilServerStopped(timeoutMs = STOP_WAIT_TIMEOUT_MS)
            } else {
                // 切往双进程前先停掉同进程 Rust 内核（如有）或主进程保活通知，避免双进程争锁 SQLite
                if (rustRuntime.isRunning) {
                    withContext(Dispatchers.IO) { rustRuntime.stop() }
                }
                MioDaemonService.sync(context, 0)
            }

            val next = buildState(updated, starting = true, errorOverride = null)
            _state.value = next
            restartAppProcess()
            next
        }
    }

    override suspend fun setRustEngineEnabled(enabled: Boolean): Result<LocalNodeServerState> = mutex.withLock {
        runCatching {
            if (enabled && !MioRustNative.isAvailable()) {
                val reason = MioRustNative.lastLoadError()?.message
                error("当前安装包未包含可用的 Rust 内核动态库${reason?.let { "：$it" }.orEmpty()}")
            }
            val current = configStore.readOrInit()
            if (current.useRustEngine == enabled) {
                val snap = buildState(current, starting = false)
                _state.value = snap
                return@runCatching snap
            }

            val updated = withContext(Dispatchers.IO) { configStore.updateUseRustEngine(enabled) }
            _state.value = buildState(updated, starting = true, errorOverride = null)

            if (current.mode.isServer) {
                // 先让 :mio_server 优雅停机并刷盘 SQLite WAL，重启后由新引擎接管同一份数据库
                MioServerProcessService.stop(context)
                waitUntilServerStopped(timeoutMs = STOP_WAIT_TIMEOUT_MS)
            } else {
                if (rustRuntime.isRunning) {
                    withContext(Dispatchers.IO) { rustRuntime.stop() }
                }
                MioDaemonService.sync(context, 0)
            }

            val next = buildState(updated, starting = true, errorOverride = null)
            _state.value = next
            restartAppProcess()
            next
        }
    }

    override suspend fun updateConfig(port: Int, exposeLan: Boolean): Result<LocalNodeServerState> = mutex.withLock {
        runCatching {
            val updated = withContext(Dispatchers.IO) { configStore.updateNetwork(port, exposeLan) }
            if (!updated.mode.isServer) {
                val snap = buildState(updated, starting = false)
                _state.value = snap
                return@runCatching snap
            }
            _state.value = buildState(updated, starting = true, errorOverride = null)
            MioServerProcessService.reload(context)
            val result = awaitAndConnectLoopback(updated.toLoopbackProfile(), timeoutMs = RELOAD_WAIT_TIMEOUT_MS)
            val snap = buildState(updated, starting = false, errorOverride = result.exceptionOrNull()?.message)
            _state.value = snap
            result.getOrThrow()
            snap
        }
    }

    override suspend fun rotateToken(): Result<LocalNodeServerState> = mutex.withLock {
        runCatching {
            val updated = withContext(Dispatchers.IO) { configStore.rotateToken() }
            if (!updated.mode.isServer) {
                val snap = buildState(updated, starting = false)
                _state.value = snap
                return@runCatching snap
            }
            _state.value = buildState(updated, starting = true, errorOverride = null)
            MioServerProcessService.reload(context)
            val result = awaitAndConnectLoopback(updated.toLoopbackProfile(), timeoutMs = RELOAD_WAIT_TIMEOUT_MS)
            val snap = buildState(updated, starting = false, errorOverride = result.exceptionOrNull()?.message)
            _state.value = snap
            result.getOrThrow()
            snap
        }
    }

    override suspend fun refreshStatus() {
        val cfg = withContext(Dispatchers.IO) { configStore.readOrInit() }
        val reachable = when {
            cfg.mode.isServer -> router.probe(cfg.toLoopbackProfile()).isSuccess
            cfg.useRustEngine && rustRuntime.isRunning -> {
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
            }
            else -> false
        }
        _state.value = buildState(cfg, starting = false, runningOverride = reachable)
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
                // 仅当当前激活的是本机（或尚未切去远端节点）时自动切至 127.0.0.1 回环，避免覆盖用户显式选中的局域网/公网节点
                if (router.nodeStore.activeNodeId.value == LOCAL_NODE_ID || router.state.value.profile.isLocal) {
                    val switch = router.connectLoopbackServer(profile, prefetchedInfo = probedInfo)
                    return switch.map { }
                }
                return Result.success(Unit)
            }
            lastError = probe.exceptionOrNull()
            delay(POLL_INTERVAL_MS)
        }
        return Result.failure(lastError ?: IllegalStateException("等待本机内核启动超时（${profile.baseUrl}）"))
    }

    private suspend fun waitUntilServerStopped(timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val status = withContext(Dispatchers.IO) { configStore.readRuntimeStatus() }
            if (status == null || !status.running) break
            delay(100L)
        }
    }

    private fun buildState(
        cfg: ResolvedLocalServerConfig,
        starting: Boolean,
        runningOverride: Boolean? = null,
        errorOverride: String? = null,
    ): LocalNodeServerState {
        val rustAvailable = MioRustNative.isAvailable()
        val runtime = if (cfg.mode.isServer) configStore.readRuntimeStatus() else null
        val embeddedRustInfo = if (cfg.mode.isEmbedded && cfg.useRustEngine) rustRuntime.currentInfo else null
        val running = runningOverride ?: when {
            cfg.mode.isServer -> runtime?.running == true
            cfg.useRustEngine -> rustRuntime.isRunning
            else -> false
        }
        val lanUrls = if (cfg.mode.isServer && cfg.exposeLan) {
            LocalNodeServerConfigStore.detectLanIpv4Addresses().map { "http://$it:${cfg.port}" }
        } else {
            emptyList()
        }
        val loopbackUrl = when {
            cfg.mode.isServer -> cfg.loopbackUrl
            embeddedRustInfo != null -> embeddedRustInfo.baseUrl
            else -> ""
        }
        val pid = when {
            !running -> null
            cfg.mode.isServer -> runtime?.pid
            cfg.useRustEngine -> Process.myPid()
            else -> null
        }
        return LocalNodeServerState(
            mode = cfg.mode,
            useRustEngine = cfg.useRustEngine && rustAvailable,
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
            processPid = pid,
            lastError = errorOverride ?: runtime?.error,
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
        private const val STOP_WAIT_TIMEOUT_MS = 4_000L
        private const val POLL_INTERVAL_MS = 180L
    }
}
