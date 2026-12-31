package com.mine.mio.core.container.android

import com.mine.mio.core.container.env.RootCommandGuard
import com.mine.mio.core.container.env.ShellBackend
import com.mine.mio.core.container.env.ShellExecRequest
import com.mine.mio.core.container.runtime.OneShotRunner
import com.mine.mio.core.container.runtime.ShellResult
import com.mine.mio.core.container.runtime.ContainerShellException
import com.mine.mio.core.container.process.ShellLaunchSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

// Android Root（UID 0）Shell 后端：通过 su（优先 -mm 进入全局 mount namespace）执行命令。
// 实现 prepareLaunch 复用 ProcessLauncher / job_output / job_input，天然支持前台转后台、流式日志、stdin 与终止进程树。
class RootShellBackend(
    private val probeTimeoutMs: Long = PROBE_TIMEOUT_MS,
) : ShellBackend {

    data class RootProbeResult(
        val available: Boolean,
        val suPath: String = "",
        val useMountMaster: Boolean = false,
        val provider: String = "",
        val uid: Int = -1,
    )

    @Volatile
    private var cachedProbe: RootProbeResult? = null

    override val id: String = "android_root"
    override val shellDisplayName: String
        get() = cachedProbe?.provider?.takeIf { it.isNotBlank() }?.let { "Root ($it)" } ?: "Root (su)"
    override val supportsContainer: Boolean = false

    fun probe(forceRefresh: Boolean = false): RootProbeResult {
        if (!forceRefresh) cachedProbe?.let { return it }
        val result = runProbe()
        cachedProbe = result
        return result
    }

    fun invalidateProbe() {
        cachedProbe = null
    }

    // 零弹窗静态初筛：仅检查常见路径与 PATH 中是否存在可执行 su，不拉起 su 进程。
    fun hasSuBinary(): Boolean = locateSuBinary() != null

    fun lastProbe(): RootProbeResult? = cachedProbe

    override fun isAvailable(envId: String): Boolean = probe(forceRefresh = false).available

    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec {
        RootCommandGuard.blockReason(request.command)?.let { throw ContainerShellException(it) }
        val probed = probe(forceRefresh = false)
        if (!probed.available || probed.suPath.isBlank()) {
            throw ContainerShellException("Root（su）不可用或未授予 Mio 超级用户权限。")
        }
        val targetCwd = request.cwd.trim().ifBlank { request.workspaceDir.absolutePath }
        val wrappedCommand = buildCwdWrappedCommand(targetCwd, request.command)
        val launchDir = request.workspaceDir.takeIf { it.isDirectory } ?: File("/")
        return ShellLaunchSpec(
            argv = buildSuArgv(probed, wrappedCommand),
            env = emptyMap(),
            workingDirectory = launchDir,
            mode = MODE_ROOT,
        )
    }

    override suspend fun execute(request: ShellExecRequest): ShellResult = withContext(Dispatchers.IO) {
        val spec = prepareLaunch(request)
        val started = System.currentTimeMillis()
        val outcome = try {
            runInterruptible {
                OneShotRunner.run(
                    argv = spec.argv,
                    env = spec.env,
                    timeoutMs = request.timeoutMs,
                    workingDirectory = spec.workingDirectory,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ContainerShellException("Root shell 启动失败：${e.message ?: e.javaClass.simpleName}")
        }
        ShellResult(
            exit = outcome.exit,
            output = outcome.output,
            truncated = outcome.truncated,
            timedOut = outcome.timedOut,
            elapsedMs = System.currentTimeMillis() - started,
            mode = spec.mode,
        )
    }

    private fun runProbe(): RootProbeResult {
        val su = locateSuBinary() ?: return RootProbeResult(available = false)
        // 优先尝试 -mm（Magisk/KSU/APatch 全局 mount namespace）；仅在老版 su 不识别 -mm 选项时回落普通 -c，
        // 若是权限被拒或授权弹窗超时则直接收手，避免弹出第二次授权窗。
        val mmOutcome = runSuId(su, useMountMaster = true)
        if (mmOutcome != null && !mmOutcome.timedOut && mmOutcome.exit == 0 && parseUid(mmOutcome.output) == 0) {
            return RootProbeResult(
                available = true,
                suPath = su,
                useMountMaster = true,
                provider = detectProvider(su),
                uid = 0,
            )
        }
        if (mmOutcome != null && shouldFallbackWithoutMountMaster(mmOutcome.timedOut, mmOutcome.output)) {
            val plainOutcome = runSuId(su, useMountMaster = false)
            if (plainOutcome != null && !plainOutcome.timedOut && plainOutcome.exit == 0 && parseUid(plainOutcome.output) == 0) {
                return RootProbeResult(
                    available = true,
                    suPath = su,
                    useMountMaster = false,
                    provider = detectProvider(su),
                    uid = 0,
                )
            }
        }
        return RootProbeResult(available = false, suPath = su)
    }

    private fun runSuId(suPath: String, useMountMaster: Boolean) = runCatching {
        val argv = if (useMountMaster) {
            listOf(suPath, "-mm", "-c", "id -u")
        } else {
            listOf(suPath, "-c", "id -u")
        }
        OneShotRunner.run(argv = argv, timeoutMs = probeTimeoutMs)
    }.getOrNull()

    private fun parseUid(output: String): Int? =
        output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.toIntOrNull()

    private fun shouldFallbackWithoutMountMaster(timedOut: Boolean, output: String): Boolean {
        if (timedOut) return false
        val lower = output.lowercase()
        if ("permission denied" in lower || "rejected" in lower) return false
        return "usage" in lower || "unknown" in lower || "invalid" in lower || "illegal" in lower || "unrecognized" in lower
    }

    private fun detectProvider(suPath: String): String {
        val versionOut = runCatching {
            OneShotRunner.run(argv = listOf(suPath, "-v"), timeoutMs = probeTimeoutMs).output
        }.getOrDefault("")
        val lower = versionOut.lowercase()
        return when {
            "magisk" in lower -> "Magisk"
            "kernelsu" in lower || "ksu" in lower -> "KernelSU"
            "apatch" in lower -> "APatch"
            File("/data/adb/ksu").exists() -> "KernelSU"
            File("/data/adb/ap").exists() -> "APatch"
            File("/data/adb/magisk").exists() -> "Magisk"
            else -> "su"
        }
    }

    private fun locateSuBinary(): String? {
        val candidates = buildList {
            addAll(KNOWN_SU_PATHS)
            System.getenv("PATH")?.split(':')?.forEach { dir ->
                if (dir.isNotBlank()) add("$dir/su")
            }
        }.distinct()
        return candidates.firstOrNull { path ->
            runCatching { File(path).let { it.isFile && it.canExecute() } }.getOrDefault(false)
        }
    }

    companion object {
        const val MODE_ROOT = "android_root"
        // 覆盖 Magisk / KSU 首次授权弹窗默认 10s 倒计时；已授权/已拒绝时实测 <300ms 返回
        private const val PROBE_TIMEOUT_MS = 15_000L
        private val KNOWN_SU_PATHS = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/debug_ramdisk/su",
            "/su/bin/su",
            "/vendor/bin/su",
        )

        internal fun buildSuArgv(probe: RootProbeResult, command: String): List<String> =
            if (probe.useMountMaster) listOf(probe.suPath, "-mm", "-c", command)
            else listOf(probe.suPath, "-c", command)

        internal fun buildCwdWrappedCommand(cwd: String, command: String): String {
            if (cwd.isBlank()) return command
            val quoted = "'" + cwd.replace("'", "'\"'\"'") + "'"
            return "cd -- $quoted && $command"
        }
    }
}
