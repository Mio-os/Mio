package com.mine.mio.server

import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.linuxenv.RootfsDoctor
import com.mine.mio.platform.rustcore.ProotLaunchRequest
import com.mine.mio.platform.rustcore.ProotLaunchSpecResult
import java.io.File

/**
 * 供 Android 嵌入式与独立 `:mio_server` Rust 核共用的 PRoot 沙箱启动规格解析器：
 * - `workenvCapabilities(engine)`：探测是否已安装至少一个可用 Linux 容器，决定是否上报 `workenv.proot` 能力；
 * - `resolveProotLaunchSpec(engine, req)`：委托 `ShellExecutor.prepareAuthorizedLaunch(..., sandboxStrict)` 生成
 *   严格锁定在容器/沙箱内的 PRoot 启动参数；`sandboxStrict = true` 时强制剥离 `/sdcard` 外部存储与技能挂载，
 *   无可用容器时显式报错（Fail-Closed，绝不降级宿主机原生 Shell）。
 */
internal object AndroidProotSandboxResolver {

    fun workenvCapabilities(engine: WorkEnvEngine, filesDir: File): List<String> {
        val legacyReady = File(filesDir, "linux_env/rootfs").isDirectory
        val installedEnv = findFirstInstalledEnvId(engine) != null
        return if (legacyReady || installedEnv) listOf("workenv.proot") else emptyList()
    }

    fun resolveProotLaunchSpec(
        engine: WorkEnvEngine,
        req: ProotLaunchRequest,
    ): ProotLaunchSpecResult {
        val envId = req.workenvId?.takeIf { it.isNotBlank() }
            ?: findFirstInstalledEnvId(engine)
            ?: error("手机端未安装可用的 Linux 容器，无法进入严格 PRoot 沙箱；请先到「设置 → 工作环境」安装 Linux 容器。")

        val sandboxDir = req.sandboxRoot.takeIf { it.isNotBlank() }?.let(::File)
            ?: engine.rootFor(envId)
            ?: engine.privateDefaultDir
        if (!sandboxDir.exists()) {
            sandboxDir.mkdirs()
        }

        val cwdFile = req.cwd.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isAbsolute }
        val externalDir = if (req.sandboxStrict) null else engine.roots(envId)?.external

        val spec = engine.shell.prepareAuthorizedLaunch(
            envId = envId,
            command = req.command,
            cwd = req.cwd.ifBlank { "/workspace" },
            external = externalDir,
            project = sandboxDir,
            cwdFile = cwdFile,
            sandboxStrict = req.sandboxStrict,
        )
        return ProotLaunchSpecResult(
            argv = spec.argv,
            env = spec.env,
            workingDirectory = spec.workingDirectory?.absolutePath,
        )
    }

    private fun findFirstInstalledEnvId(engine: WorkEnvEngine): String? {
        val dirs = engine.store.envsDir().listFiles { f -> f.isDirectory } ?: return null
        return dirs
            .sortedBy { it.name }
            .firstOrNull { dir -> RootfsDoctor.check(dir) is LinuxEnvStatus.Installed }
            ?.name
    }
}
