package com.mine.mio.core.container.android

import android.util.Base64
import com.mine.mio.core.domain.privilege.AdbShellExecutor
import com.mine.mio.core.domain.privilege.AdbShellOutcome
import com.mine.mio.core.domain.privilege.PrivilegedShellExecutor
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.container.env.HostPrivilegeGateway
import com.mine.mio.core.container.env.RootCommandGuard
import com.mine.mio.core.container.runtime.OneShotRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

// 统一特权 Shell 执行器实现：按当前实得档位自动路由 Root (su -mm) 或 Shizuku ADB，
// 同时提供无损二进制 stdout 读取供 core:mobile 做免弹窗 screencap -p 截屏。
class AndroidPrivilegedShellExecutor(
    private val privilegeGateway: HostPrivilegeGateway,
    private val rootBackend: RootShellBackend,
    private val adbExecutor: AdbShellExecutor? = null,
) : PrivilegedShellExecutor {

    override fun effectiveTier(): AndroidPrivilegeTier = privilegeGateway.effectiveTier()

    override suspend fun exec(command: String, timeoutMs: Long): AdbShellOutcome = withContext(Dispatchers.IO) {
        val tier = effectiveTier()
        if (tier == AndroidPrivilegeTier.ROOT || (tier == AndroidPrivilegeTier.ADB && adbExecutor?.isRootUid == true)) {
            RootCommandGuard.blockReason(command)?.let { reason ->
                return@withContext AdbShellOutcome(-1, reason)
            }
        }
        when (tier) {
            AndroidPrivilegeTier.ROOT -> {
                val probe = rootBackend.probe(forceRefresh = false)
                if (!probe.available || probe.suPath.isBlank()) {
                    // Shizuku-as-Root（adbIsRoot == true 但无 su）回退至 root-mode Shizuku 执行
                    val adb = adbExecutor
                    if (adb != null && adb.ready && adb.isRootUid) {
                        return@withContext adb.exec(command, cwd = null, timeoutMs = timeoutMs)
                    }
                    return@withContext AdbShellOutcome(-1, "Root（su）不可用或未授权")
                }
                try {
                    val res = runInterruptible {
                        OneShotRunner.run(
                            argv = RootShellBackend.buildSuArgv(probe, command),
                            timeoutMs = timeoutMs,
                        )
                    }
                    AdbShellOutcome(exitCode = res.exit, output = res.output, timedOut = res.timedOut)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AdbShellOutcome(-1, "Root 命令执行失败：${e.message ?: e.javaClass.simpleName}")
                }
            }
            AndroidPrivilegeTier.ADB -> {
                adbExecutor?.exec(command, cwd = null, timeoutMs = timeoutMs)
                    ?: AdbShellOutcome(-1, "ADB（Shizuku）未就绪")
            }
            AndroidPrivilegeTier.STANDARD -> AdbShellOutcome(-1, "当前处于标准权限档位")
        }
    }

    override suspend fun execRawBytes(command: String, timeoutMs: Long): Pair<Int, ByteArray> =
        withContext(Dispatchers.IO) {
            when (effectiveTier()) {
                AndroidPrivilegeTier.ROOT -> {
                    val probe = rootBackend.probe(forceRefresh = false)
                    if (probe.available && probe.suPath.isNotBlank()) {
                        execRootRawBytes(command, timeoutMs)
                    } else if (adbExecutor?.ready == true && adbExecutor.isRootUid) {
                        execAdbRawBytes(command, timeoutMs)
                    } else {
                        -1 to ByteArray(0)
                    }
                }
                AndroidPrivilegeTier.ADB -> execAdbRawBytes(command, timeoutMs)
                AndroidPrivilegeTier.STANDARD -> (-1 to ByteArray(0))
            }
        }

    private suspend fun execAdbRawBytes(command: String, timeoutMs: Long): Pair<Int, ByteArray> {
        val adb = adbExecutor ?: return (-1 to ByteArray(0))
        val res = adb.exec("($command) | base64", cwd = null, timeoutMs = timeoutMs)
        if (res.exitCode != 0 || res.output.isBlank()) return (res.exitCode to ByteArray(0))
        val decoded = runCatching { Base64.decode(res.output.trim(), Base64.DEFAULT) }
            .getOrElse { ByteArray(0) }
        return if (decoded.isEmpty()) (-1 to ByteArray(0)) else (0 to decoded)
    }

    private fun execRootRawBytes(command: String, timeoutMs: Long): Pair<Int, ByteArray> {
        val probe = rootBackend.probe(forceRefresh = false)
        if (!probe.available || probe.suPath.isBlank()) return -1 to ByteArray(0)
        val process = runCatching {
            ProcessBuilder(RootShellBackend.buildSuArgv(probe, command))
                .redirectErrorStream(false)
                .start()
        }.getOrNull() ?: return -1 to ByteArray(0)
        val buffer = ByteArrayOutputStream()
        val reader = Thread {
            runCatching {
                process.inputStream.use { input ->
                    val chunk = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        if (total + n <= MAX_RAW_BYTES) {
                            buffer.write(chunk, 0, n)
                            total += n
                        }
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        val errDrainer = Thread {
            runCatching {
                process.errorStream.use { err ->
                    val sink = ByteArray(4096)
                    while (err.read(sink) >= 0) {
                        // 持续排空 stderr，防 su 告警写满管道缓冲区导致 stdout 死锁
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        return try {
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                reader.join(500L)
                errDrainer.join(500L)
                return -1 to ByteArray(0)
            }
            reader.join(1_000L)
            errDrainer.join(500L)
            process.exitValue() to buffer.toByteArray()
        } catch (e: InterruptedException) {
            process.destroyForcibly()
            throw e
        }
    }

    companion object {
        // 截屏原始 PNG 安全上限 24MB，防止异常命令撑爆堆内存
        private const val MAX_RAW_BYTES = 24 * 1024 * 1024
    }
}
