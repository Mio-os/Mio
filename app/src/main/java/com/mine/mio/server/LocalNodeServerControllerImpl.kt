package com.mine.mio.server

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.mine.mio.core.domain.remote.LocalNodeServerController
import com.mine.mio.core.domain.remote.LocalNodeServerState
import com.mine.mio.core.model.NodeRuntimeMode
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.feature.datamanage.RestartActivity
import com.mine.mio.infra.MioDaemonService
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
 * 主 UI 进程的本机 Server 控制器：
 * - `EMBEDDED ↔ SERVER` 切换时先落盘配置、收口旧进程（停 `:mio_server` 或停主进程保活）并经 `:restart` 跳板洁净重启，
 *   彻底杜绝双进程并发持有 Room / DataStore 句柄；
 * - 已处于 `SERVER` 模式时修改端口 / 局域网暴露 / 轮换令牌直接热重载 `:mio_server` HTTP 端点并自动重连 `127.0.0.1` 回环，无需重启界面。
 */
internal class LocalNodeServerControllerImpl(
    private val context: Context,
    private val configStore: LocalNodeServerConfigStore,
    private val router: BackendRouter,
) : LocalNodeServerController {

    private val mutex = Mutex()
    private val _state = MutableStateFlow(buildState(configStore.readOrInit(), starting = false))
    override val state: StateFlow<LocalNodeServerState> = _state.asStateFlow()

    /**
     * 当 Android 启动于 `SERVER` 模式时由 `MioApp.onCreate()` 异步调用：
     * 拉起独立 `:mio_server` 进程，等待 `127.0.0.1:<port>/api/v1/info` 就绪，并自动把 `BackendRouter` 切至回环连接。
     */
    suspend fun bootstrapOnAppStart() = mutex.withLock {
        val cfg = configStore.readOrInit()
        if (!cfg.mode.isServer) {
            _state.value = buildState(cfg, starting = false)
            return@withLock
        }
        _state.value = buildState(cfg, starting = true, errorOverride = null)
        MioServerProcessService.start(context)
        val connected = awaitAndConnectLoopback(cfg, timeoutMs = STARTUP_WAIT_TIMEOUT_MS)
        _state.value = buildState(
            cfg = cfg,
            starting = false,
            errorOverride = connected.exceptionOrNull()?.message,
        )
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
                // 切回单进程前先让 :mio_server 完整落盘并关闭 6 个 SQLite 库
                MioServerProcessService.stop(context)
                waitUntilServerStopped(timeoutMs = STOP_WAIT_TIMEOUT_MS)
            } else {
                // 切往双进程前先停掉主进程单进程保活通知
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
            val result = awaitAndConnectLoopback(updated, timeoutMs = RELOAD_WAIT_TIMEOUT_MS)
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
            val result = awaitAndConnectLoopback(updated, timeoutMs = RELOAD_WAIT_TIMEOUT_MS)
            val snap = buildState(updated, starting = false, errorOverride = result.exceptionOrNull()?.message)
            _state.value = snap
            result.getOrThrow()
            snap
        }
    }

    override suspend fun refreshStatus() {
        val cfg = withContext(Dispatchers.IO) { configStore.readOrInit() }
        val reachable = if (cfg.mode.isServer) {
            router.probe(cfg.toLoopbackProfile()).isSuccess
        } else {
            false
        }
        _state.value = buildState(cfg, starting = false, runningOverride = reachable)
    }

    private suspend fun awaitAndConnectLoopback(
        cfg: ResolvedLocalServerConfig,
        timeoutMs: Long,
    ): Result<Unit> {
        val profile = cfg.toLoopbackProfile()
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastError: Throwable? = null
        while (System.currentTimeMillis() < deadline) {
            val probe = router.probe(profile)
            if (probe.isSuccess) {
                // 仅当当前激活的是本机（或尚未切去远端节点）时自动切至 127.0.0.1 回环，避免覆盖用户显式选中的局域网/公网节点
                if (router.nodeStore.activeNodeId.value == LOCAL_NODE_ID || router.state.value.profile.isLocal) {
                    val switch = router.connectLoopbackServer(profile)
                    return switch.map { }
                }
                return Result.success(Unit)
            }
            lastError = probe.exceptionOrNull()
            delay(POLL_INTERVAL_MS)
        }
        return Result.failure(lastError ?: IllegalStateException("等待本机 Server 启动超时（${cfg.loopbackUrl}）"))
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
        val runtime = configStore.readRuntimeStatus()
        val running = runningOverride ?: (cfg.mode.isServer && runtime?.running == true)
        val lanUrls = if (cfg.exposeLan) {
            LocalNodeServerConfigStore.detectLanIpv4Addresses().map { "http://$it:${cfg.port}" }
        } else {
            emptyList()
        }
        return LocalNodeServerState(
            mode = cfg.mode,
            running = running,
            starting = starting,
            port = cfg.port,
            exposeLan = cfg.exposeLan,
            nodeId = cfg.nodeId,
            nodeName = cfg.nodeName,
            token = cfg.token,
            loopbackUrl = cfg.loopbackUrl,
            lanUrls = lanUrls,
            processPid = if (running) runtime?.pid else null,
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
        private const val STARTUP_WAIT_TIMEOUT_MS = 20_000L
        private const val RELOAD_WAIT_TIMEOUT_MS = 10_000L
        private const val STOP_WAIT_TIMEOUT_MS = 4_000L
        private const val POLL_INTERVAL_MS = 180L
    }
}
