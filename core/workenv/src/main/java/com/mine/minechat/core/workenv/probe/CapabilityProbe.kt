package com.mine.minechat.core.workenv.probe

import android.os.Build
import android.system.Os
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import com.mine.minechat.core.workenv.linuxenv.ProotCommand
import java.io.File
import java.util.concurrent.TimeUnit

// 能力探针（降级链判据）：惰性一次 + 内存缓存；真 exec（非只 canExecute），失败不报错只置 false。
// busybox 走符号链接、jq 经 proot 追踪、proot 两件套齐备才真 exec；
// rootfsStatus 不进缓存，get() 现取（安装/卸载随时发生）。
class CapabilityProbe(
    private val locator: BinaryLocator,
    private val abiProvider: () -> String = { Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown" },
    // busybox 符号链接落点（可写目录）；null = 不探测 busybox
    private val busyboxLinkDir: File? = null,
    // proot 追踪的 PROOT_TMP_DIR/TMPDIR 落点（与生产执行链同源）；null = jq 回落裸 exec
    private val prootTmpDir: File? = null,
    private val rootfsStatusProvider: () -> String = { "" },
) {

    @Volatile
    private var cached: WorkEnvCapability? = null

    fun get(): WorkEnvCapability {
        val base = cached ?: synchronized(this) { cached ?: probe().also { cached = it } }
        return base.copy(rootfsStatus = rootfsStatusProvider())
    }

    // 测试/排障用：丢弃缓存，下次 get() 重新探测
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

    // 跑 <binary> --version 取首行；不可用/超时/非零退出 = null
    private fun execVersion(binary: File?): String? =
        binary?.let { execFirstLine(listOf(it.absolutePath, "--version")) }

    // busybox 特例：busybox 以 argv[0] basename 解析 applet，伪装名直接 exec 必 127；
    // 正当消费形态 = 在可写目录建名为 busybox 的符号链接指向 .so，再无参 exec 打版本横幅。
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

    // jq 特例：jq = glibc 静态件，app-uid 裸 exec 必被 zygote seccomp SIGSYS 杀；
    // 唯一消费语境 = proot 容器内（proot 拦截 SIGSYS 仿真 -ENOSYS ⇒ 容器内满血）。
    // 故 proot 两件套齐备则经 proot 追踪 exec；缺席回落裸 exec。
    private fun execJq(jq: File?, prootExec: File?, prootLoader: File?): String? {
        if (jq == null) return null
        if (prootExec == null || prootLoader == null || prootTmpDir == null) return execVersion(jq)
        prootTmpDir.mkdirs()
        return execFirstLine(
            listOf(prootExec.absolutePath, jq.absolutePath, "--version"),
            ProotCommand.env(prootLoader, prootTmpDir),
        )
    }

    // proot 特例（两件套齐备才算在场）：exec 件 --version，loader 件经 env PROOT_LOADER 喂绝对路径
    private fun execProot(exec: File?, loader: File?): String? {
        if (exec == null || loader == null) return null
        return execFirstLine(
            listOf(exec.absolutePath, "--version"),
            mapOf("PROOT_LOADER" to loader.absolutePath),
        )
    }

    // 公共 exec 收尾：超时杀进程、非零退出/异常 = null，成功取 stdout 首个非空行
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

    internal companion object {
        const val PROOT_EXEC_TOOL = "proot_exec"
        const val PROOT_LOADER_TOOL = "proot_loader"
    }
}
