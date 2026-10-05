package com.mine.minechat.core.workenv.probe

import android.os.Build
import android.system.Os
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import com.mine.minechat.core.workenv.linuxenv.ProotCommand
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 能力探针（方案 L1 降级链的判据）：惰性一次 + 内存缓存。
 *
 * **真 exec**（非只 canExecute）——OEM 管控/链接器缺库/ABI 不符都会在这一步现形；
 * 任何一项失败都**不报错**，只是 capability=false ⇒ 上层自动走 Kotlin 回退引擎（M1）或灰显（M2 项）。
 * rg 直接 `--version`；busybox 特例走 [busyboxLinkDir] 符号链接（见 [execBusybox]）；
 * jq 特例**经 proot 追踪 exec**（= 消费语境，见 [execJq]，2026-10-05 真机诊断定形）；
 * proot 两件套齐备才真 exec（见 [execProot]，M2方案 §3.6）。
 * [rootfsStatusProvider] = 镜像状态人读摘要（**不进缓存**，get() 现取——安装/卸载随时发生）。
 */
class CapabilityProbe(
    private val locator: BinaryLocator,
    private val abiProvider: () -> String = { Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown" },
    /** busybox 符号链接落点（可写目录，Engine 传 `filesDir/workenv/bin`）；null = 不探测 busybox。 */
    private val busyboxLinkDir: File? = null,
    /** proot 追踪的 PROOT_TMP_DIR/TMPDIR 落点（Engine 传 `filesDir/workenv/tmp`，与生产执行链同源）；null = jq 回落裸 exec。 */
    private val prootTmpDir: File? = null,
    private val rootfsStatusProvider: () -> String = { "" },
) {

    @Volatile
    private var cached: WorkEnvCapability? = null

    fun get(): WorkEnvCapability {
        val base = cached ?: synchronized(this) { cached ?: probe().also { cached = it } }
        return base.copy(rootfsStatus = rootfsStatusProvider())
    }

    /** 测试/排障用：丢弃缓存，下次 [get] 重新探测。 */
    fun invalidate() {
        synchronized(this) { cached = null }
    }

    private fun probe(): WorkEnvCapability {
        val rg = execVersion(locator.ripgrep)
        val busybox = execBusybox(locator.busybox)
        val prootExec = locator.locate(PROOT_EXEC_TOOL)
        val prootLoader = locator.locate(PROOT_LOADER_TOOL)
        val jq = execJq(locator.jq, prootExec, prootLoader)
        val toybox = locator.toybox != null
        val proot = execProot(prootExec, prootLoader)
        val detail = listOfNotNull(
            rg?.let { "rg: $it" } ?: "rg: 缺（grep 走 Kotlin 回退）",
            busybox?.let { "busybox: $it" },
            jq?.let { "jq: $it" },
            "toybox: " + if (toybox) "在场" else "缺",
            proot?.let { "proot: $it" } ?: "proot: 缺（shell 不可用）",
        ).joinToString(" / ")
        return WorkEnvCapability(
            abi = abiProvider(),
            ripgrep = rg != null,
            busybox = busybox != null,
            jq = jq != null,
            toybox = toybox,
            detail = detail,
            proot = proot != null,
        )
    }

    /** 跑 `<binary> --version` 取首行；不可用/超时/非零退出 = null。 */
    private fun execVersion(binary: File?): String? =
        binary?.let { execFirstLine(listOf(it.absolutePath, "--version")) }

    /**
     * busybox 特例（PEFM00 实测定形 2026-10-04）：busybox 以 argv[0] basename 解析 applet，
     * 伪装名 `libbusybox.so` 永远不是 applet ⇒ 直接 exec 必 127「applet not found」，且官方静态构建
     * 无 `--version` applet 参数。**正当消费形态** = 在可写目录建名为 `busybox` 的符号链接指向
     * nativeLibraryDir 里的 .so（execve 权限/SELinux 判定走目标 inode，与直接 exec 等价），
     * 无参 exec 打版本横幅（exit 0，PEFM00 实测）。M2 shell 工具沿用同形态（NOTICE.md 已登记）。
     */
    private fun execBusybox(binary: File?): String? {
        if (binary == null || busyboxLinkDir == null) return null
        return try {
            busyboxLinkDir.mkdirs()
            val link = File(busyboxLinkDir, "busybox")
            link.delete()
            Os.symlink(binary.absolutePath, link.absolutePath)
            execFirstLine(listOf(link.absolutePath))
        } catch (e: Exception) {
            null
        }
    }

    /**
     * jq 特例（2026-10-05 真机诊断定形，CapabilityProbeSmokeTest 实证）：官方 `jq-linux-arm64`
     * = glibc 静态件，启动必调 `set_robust_list` / `rseq`——两者不在 zygote seccomp 白名单
     * ⇒ app-uid **裸 exec 必被 SIGSYS 杀**（exit 159、零输出；adb shell 域无此过滤器所以绿）。
     * 而 jq 在 MineChat 的**唯一消费语境 = proot 容器内**（shell 面 / HostBinFarm）：proot
     * （Termux 形态）拦截 seccomp SIGSYS 并仿真为 -ENOSYS，glibc 优雅降级 ⇒ jq 容器内满血。
     * 故探针对齐消费语境：proot 两件套 + [prootTmpDir] 齐备则**经 proot 追踪** exec `--version`；
     * proot 缺席回落裸 exec（glibc 件在 app-uid 必缺席——但那时 shell 整体不可用，语义自洽）。
     */
    private fun execJq(jq: File?, prootExec: File?, prootLoader: File?): String? {
        if (jq == null) return null
        if (prootExec == null || prootLoader == null || prootTmpDir == null) return execVersion(jq)
        prootTmpDir.mkdirs()
        return execFirstLine(
            listOf(prootExec.absolutePath, jq.absolutePath, "--version"),
            ProotCommand.env(prootLoader, prootTmpDir),
        )
    }

    /**
     * proot 特例（M2-D8 两件套齐备才算在场）：exec 件 `--version`，loader 件经 env
     * PROOT_LOADER 喂绝对路径（T13 真机发现：不设则走 Termux 缺省路径告警污染输出）。
     */
    private fun execProot(exec: File?, loader: File?): String? {
        if (exec == null || loader == null) return null
        return execFirstLine(
            listOf(exec.absolutePath, "--version"),
            mapOf("PROOT_LOADER" to loader.absolutePath),
        )
    }

    /** 公共 exec 收尾：超时杀进程、非零退出/异常 = null，成功取 stdout 首个非空行。 */
    private fun execFirstLine(cmd: List<String>, env: Map<String, String> = emptyMap()): String? = try {
        val process = ProcessBuilder(cmd).redirectErrorStream(true)
            .apply { environment().putAll(env) }
            .start()
        val finished = process.waitFor(WorkEnvLimits.PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            return null
        }
        if (process.exitValue() != 0) return null
        process.inputStream.bufferedReader().useLines { lines ->
            lines.map { it.trim() }.firstOrNull { it.isNotEmpty() }
        }
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val PROOT_EXEC_TOOL = "proot_exec"
        const val PROOT_LOADER_TOOL = "proot_loader"
    }
}
