package com.mine.mio.core.container.probe

import com.mine.mio.core.model.ContainerCapability
import com.mine.mio.core.container.env.HostBinaryLocator
import com.mine.mio.core.container.filecore.ContainerLimits
import java.io.File
import java.util.concurrent.TimeUnit

// 能力探针（降级链判据）：惰性一次 + 内存缓存；真 exec（非只 canExecute），失败不报错只置 false。
// supportsContainer=true 时探测 proot 两件套；桌面/服务器形态跳过 proot 探测并汇报宿主机 OS 与 Shell 能力。
class CapabilityProbe(
    private val locator: HostBinaryLocator,
    private val abiProvider: () -> String = { System.getProperty("os.arch").orEmpty().ifBlank { "unknown" } },
    private val rootfsStatusProvider: () -> String = { "" },
    private val osName: String = System.getProperty("os.name").orEmpty().ifBlank { "JVM" },
    private val shellNameProvider: () -> String = { "sh" },
    private val supportsContainer: Boolean = true,
    private val shellAvailableProvider: (() -> Boolean)? = null,
) {

    @Volatile
    private var cached: ContainerCapability? = null

    fun get(): ContainerCapability {
        val base = cached ?: synchronized(this) { cached ?: probe().also { cached = it } }
        return base.copy(rootfsStatus = rootfsStatusProvider())
    }

    // 测试/排障用：丢弃缓存，下次 get() 重新探测
    fun invalidate() {
        synchronized(this) { cached = null }
    }

    private fun probe(): ContainerCapability {
        val rg = execVersion(locator.ripgrep)
        val toybox = locator.toybox != null
        val proot = if (supportsContainer) {
            execProot(locator.locate(PROOT_EXEC_TOOL), locator.locate(PROOT_LOADER_TOOL))
        } else {
            null
        }
        val shellName = shellNameProvider()
        val hostShellOk = shellAvailableProvider?.invoke() ?: (proot != null)
        val detail = if (supportsContainer) {
            listOfNotNull(
                rg?.let { "rg: $it" } ?: "rg: 缺（grep 走 Kotlin 回退）",
                "toybox: " + if (toybox) "在场" else "缺",
                proot?.let { "proot: $it" } ?: "proot: 缺（仅容器不可用，原生 Shell 可用）",
            ).joinToString(" / ")
        } else {
            listOf(
                "os: $osName",
                "shell: $shellName（${if (hostShellOk) "可用" else "不可用"}）",
                rg?.let { "rg: $it" } ?: "rg: 缺（grep 走 Kotlin 回退）",
            ).joinToString(" / ")
        }
        return ContainerCapability(
            abi = abiProvider(),
            ripgrep = rg != null,
            toybox = toybox,
            detail = detail,
            proot = if (supportsContainer) proot != null else hostShellOk,
            osName = osName,
            shellName = shellName,
            supportsContainer = supportsContainer,
        )
    }

    // 跑 <binary> --version 取首行；不可用/超时/非零退出 = null
    private fun execVersion(binary: File?): String? =
        binary?.let { execFirstLine(listOf(it.absolutePath, "--version")) }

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
        val finished = process.waitFor(ContainerLimits.PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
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

    companion object {
        const val PROOT_EXEC_TOOL = "proot_exec"
        const val PROOT_LOADER_TOOL = "proot_loader"
    }
}
