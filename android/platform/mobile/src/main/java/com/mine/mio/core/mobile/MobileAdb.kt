package com.mine.mio.core.mobile

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.privilege.AdbShellExecutor
import com.mine.mio.core.domain.privilege.AdbShellOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

// ADB（Shizuku shell）通道（M3）：shell uid 执行系统级命令——input 手势（安全弹窗/自绘菜单兜底）、
// uiautomator dump（无障碍树进不去的界面）、am/pm 等。状态三态见 MobileAdbState（domain）。
// 执行体 = MobileShellService（Shizuku UserService；官方 newProcess 已私有化，UserService 是指定替代）；
// binder 接上即自动绑定，随 binder 死亡自动重绑（Shizuku 重启后服务会被杀，需重新 bindUserService）。
class MobileAdb(private val appContext: Context) : AdbShellExecutor {

    private val _state = MutableStateFlow(MobileAdbState.UNAVAILABLE)
    val state: StateFlow<MobileAdbState> = _state.asStateFlow()

    override val ready: Boolean get() = _state.value == MobileAdbState.READY

    override val isRootUid: Boolean
        get() = ready && runCatching { Shizuku.getUid() == 0 }.getOrDefault(false)

    @Volatile
    private var shell: IMobileShellService? = null

    private val bindLock = Any()

    @Volatile
    private var binding = false

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(appContext, MobileShellService::class.java),
    )
        .daemon(false)
        .processNameSuffix("shell")
        .tag("mobile_shell")
        .version(USER_SERVICE_VERSION)

    init {
        // binder 生死与授权结果实时驱动状态（Shizuku 未装时注册静默失败 = 恒 UNAVAILABLE）
        runCatching {
            Shizuku.addBinderReceivedListener(Shizuku.OnBinderReceivedListener { refreshState() })
            Shizuku.addBinderDeadListener(
                Shizuku.OnBinderDeadListener {
                    shell = null
                    binding = false
                    refreshState()
                },
            )
            Shizuku.addRequestPermissionResultListener(
                Shizuku.OnRequestPermissionResultListener { _, _ -> refreshState() },
            )
        }
        refreshState()
    }

    fun refreshState() {
        _state.value = runCatching {
            when {
                !Shizuku.pingBinder() -> MobileAdbState.UNAVAILABLE
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> MobileAdbState.READY
                else -> MobileAdbState.UNAUTHORIZED
            }
        }.getOrDefault(MobileAdbState.UNAVAILABLE)
        if (ready) ensureBound()
    }

    // 发起授权（Shizuku 应用弹授权页；binder 未活时静默——设置页文案引导先启动 Shizuku）
    fun requestPermission() {
        runCatching { if (Shizuku.pingBinder()) Shizuku.requestPermission(REQUEST_CODE) }.onFailure {
            refreshState()
        }
    }

    // shell 执行：经 UserService binder（首次绑定 ~百 ms，未接上等一小会）；未就绪 = 可读错误
    suspend fun run(command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): AdbResult {
        val outcome = exec(command = command, cwd = null, timeoutMs = timeoutMs)
        return AdbResult(outcome.exitCode, outcome.output)
    }

    override suspend fun exec(command: String, cwd: String?, timeoutMs: Long): AdbShellOutcome =
        withContext(Dispatchers.IO) {
            if (!ready) {
                return@withContext AdbShellOutcome(FAILED_EXIT, "ADB（Shizuku）未就绪：请安装并启动 Shizuku 后授权")
            }
            ensureBound()
            val deadline = System.currentTimeMillis() + BIND_WAIT_MS
            while (shell == null && System.currentTimeMillis() < deadline) delay(BIND_POLL_MS)
            val service = shell
                ?: return@withContext AdbShellOutcome(
                    FAILED_EXIT,
                    "ADB 命令服务未接上（Shizuku 会话可能已断开，请重启 Shizuku 后重试）",
                )
            val timeout = clampTimeoutMs(timeoutMs)
            val raw = runCatching {
                if (cwd.isNullOrBlank()) service.exec(command, timeout) else service.execInDir(command, cwd, timeout)
            }.getOrElse { err ->
                if (err is android.os.DeadObjectException) {
                    synchronized(bindLock) {
                        if (shell === service) shell = null
                        binding = false
                    }
                }
                return@withContext AdbShellOutcome(FAILED_EXIT, "ADB 调用失败：${err.message}")
            }
            val exit = raw.removePrefix("exit=").substringBefore('\n').toIntOrNull() ?: FAILED_EXIT
            val output = raw.substringAfter('\n', "")
            AdbShellOutcome(exit, output, timedOut = exit == FAILED_EXIT && output.startsWith("[超时 已强杀]"))
        }

    private fun ensureBound() {
        synchronized(bindLock) {
            if (shell != null || binding || !ready) return
            binding = true
        }
        runCatching {
            Shizuku.bindUserService(
                userServiceArgs,
                object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, service: IBinder) {
                        synchronized(bindLock) {
                            shell = IMobileShellService.Stub.asInterface(service)
                            binding = false
                        }
                    }

                    override fun onServiceDisconnected(name: ComponentName) {
                        synchronized(bindLock) {
                            shell = null
                            binding = false
                        }
                    }
                },
            )
        }.onFailure {
            synchronized(bindLock) { binding = false }
        }
    }

    data class AdbResult(val exitCode: Int, val output: String)

    companion object {
        const val FAILED_EXIT = -999
        private const val REQUEST_CODE = 2002
        private const val USER_SERVICE_VERSION = 1
        private const val DEFAULT_TIMEOUT_MS = 15_000L
        private const val BIND_WAIT_MS = 3_000L
        private const val BIND_POLL_MS = 50L

        internal fun clampTimeoutMs(timeoutMs: Long): Int =
            timeoutMs.coerceIn(1_000L, Int.MAX_VALUE.toLong()).toInt()
    }
}
