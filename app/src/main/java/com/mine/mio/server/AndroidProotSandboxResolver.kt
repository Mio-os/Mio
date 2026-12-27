package com.mine.mio.server

import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.workenv.WorkEnvEngine
import com.mine.mio.core.workenv.WorkEnvRepositoryImpl
import com.mine.mio.core.workenv.env.ShellExecRequest
import com.mine.mio.core.workenv.env.ShellTarget
import com.mine.mio.core.workenv.linuxenv.RootfsDoctor
import com.mine.mio.core.workenv.probe.CapabilityProbe
import com.mine.mio.platform.rustcore.AndroidHostFsDelegate
import com.mine.mio.platform.rustcore.AndroidWorkEnvStatusResult
import com.mine.mio.platform.rustcore.PrivilegedDirItem
import com.mine.mio.platform.rustcore.PrivilegedExecRequest
import com.mine.mio.platform.rustcore.PrivilegedExecResult
import com.mine.mio.platform.rustcore.ProotLaunchRequest
import com.mine.mio.platform.rustcore.ProotLaunchSpecResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 供 Android 主进程 Rust 核使用的 WorkEnv 宿主机解析桥：
 * - `workenvCapabilities(engine)`：探测是否已安装至少一个可用 Linux 容器，决定是否上报 `workenv.proot`；
 * - `resolveContainerRootfsDir(engine, envId)`：与 JVM `WorkEnvFileRepositoryImpl` 1:1 对齐，仅返回已安装容器的 `rootfs/`；
 * - `resolveProotLaunchSpec(engine, req)`：
 *   - `sandboxStrict = false`（显式 `target="container"`）：强校验已绑定 `workenvId`，绝不乱抓其他容器串台；
 *   - `sandboxStrict = true`（严格 OS 沙箱）：优先用绑定容器，纯工作区未绑容器时回退首个已装 PRoot 底座并剥离 `/sdcard`；
 * - `executePrivilegedShell(engine, req)`：委托 `engine.shellRouter` 执行 `adb`（Shizuku）/ `root`（su）并过授权与防变砖护栏；
 * - `createHostFsDelegate(engine)`：委托 `WorkEnvRepositoryImpl` 与 `engine.defaultNativeDir` 提供手机存储/特权目录根列表。
 */
internal object AndroidProotSandboxResolver {

    fun workenvCapabilities(engine: WorkEnvEngine, @Suppress("UNUSED_PARAMETER") filesDir: File): List<String> {
        val prootBinsReady =
            engine.binaryLocator.locate(CapabilityProbe.PROOT_EXEC_TOOL)?.canExecute() == true &&
                engine.binaryLocator.locate(CapabilityProbe.PROOT_LOADER_TOOL)?.canExecute() == true
        val installedEnv = findFirstInstalledEnvId(engine) != null
        return if (prootBinsReady && installedEnv) listOf("workenv.proot") else emptyList()
    }

    fun resolveContainerRootfsDir(engine: WorkEnvEngine, envId: String): String? {
        if (envId.isBlank()) return null
        val envDir = engine.envDirFor(envId) ?: return null
        if (RootfsDoctor.check(envDir) !is LinuxEnvStatus.Installed) return null
        return RootfsDoctor.envRootTree(envDir).takeIf { it.isDirectory }?.absolutePath
    }

    fun resolveProotLaunchSpec(
        engine: WorkEnvEngine,
        req: ProotLaunchRequest,
    ): ProotLaunchSpecResult {
        val boundEnvId = req.workenvId?.takeIf { it.isNotBlank() }
        val envId = if (req.sandboxStrict) {
            boundEnvId
                ?: findFirstInstalledEnvId(engine)
                ?: error("手机端未安装可用的 Linux 容器，无法进入严格 PRoot 沙箱；请先到「设置 → 工作环境」安装 Linux 容器。")
        } else {
            boundEnvId
                ?: error("当前会话未绑定工作环境（容器），请先在「绑定」页选择工作环境（或使用 target=native 运行原生 Shell）。")
        }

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
            allowNetwork = req.allowNetwork,
        )
        return ProotLaunchSpecResult(
            argv = spec.argv,
            env = spec.env,
            workingDirectory = spec.workingDirectory?.absolutePath,
        )
    }

    suspend fun executePrivilegedShell(
        engine: WorkEnvEngine,
        req: PrivilegedExecRequest,
    ): PrivilegedExecResult {
        val target = when (req.target.trim().lowercase()) {
            "adb" -> ShellTarget.ADB
            "root" -> ShellTarget.ROOT
            else -> error("不支持的特权执行轨：${req.target}")
        }
        val workspaceDir = req.sandboxRoot.takeIf { it.isNotBlank() }?.let(::File)
            ?.takeIf { it.isDirectory }
            ?: engine.defaultNativeDir
        val cwdFile = req.cwd.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isAbsolute }
            ?: workspaceDir
        val result = engine.shellRouter.execute(
            ShellExecRequest(
                envId = req.workenvId.orEmpty(),
                command = req.command,
                cwd = req.cwd.ifBlank { workspaceDir.absolutePath },
                cwdFile = cwdFile,
                timeoutMs = req.timeoutMs.coerceIn(1_000L, 300_000L),
                workspaceDir = workspaceDir,
                externalDir = engine.defaultNativeRoots().external,
                skillsDir = engine.skillsDir,
                allowHostDirect = true,
                target = target,
            ),
        )
        return PrivilegedExecResult(
            exitCode = result.exit,
            output = result.output,
            timedOut = result.timedOut,
        )
    }

    fun defaultShellTrack(engine: WorkEnvEngine): String? {
        val gw = engine.privilegeGateway ?: return null
        val effective = gw.effectiveTier()
        val desired = gw.defaultShellTrack()
        return when {
            desired == AndroidPrivilegeTier.ROOT && effective == AndroidPrivilegeTier.ROOT -> "root"
            desired.atLeast(AndroidPrivilegeTier.ADB) && effective.atLeast(AndroidPrivilegeTier.ADB) -> "adb"
            else -> null
        }
    }

    fun workenvEnvStatus(engine: WorkEnvEngine, filesDir: File): AndroidWorkEnvStatusResult {
        val tier = when (engine.privilegeGateway?.effectiveTier()) {
            AndroidPrivilegeTier.ROOT -> "root"
            AndroidPrivilegeTier.ADB -> "adb"
            else -> "standard"
        }
        val sharedRoot = engine.grantedSharedStorageRoot()?.path
        return AndroidWorkEnvStatusResult(
            privilegeTier = tier,
            prootReady = workenvCapabilities(engine, filesDir).contains("workenv.proot"),
            allFilesGranted = !sharedRoot.isNullOrBlank(),
            sharedStorageRoot = sharedRoot,
        )
    }

    fun createHostFsDelegate(engine: WorkEnvEngine): AndroidHostFsDelegate {
        val repo = WorkEnvRepositoryImpl(engine)
        val priv = engine.privilegedFileBridge
        return object : AndroidHostFsDelegate {
            override fun defaultWorkspaceDir(): String = engine.defaultNativeDir.absolutePath

            override fun allowedHostRoots(): List<String> =
                listOfNotNull(engine.grantedSharedStorageRoot()?.path)

            override suspend fun browseRoots(workenvId: String): HostDirectoryRoots =
                repo.browseRoots(workenvId)

            override suspend fun listDirectories(
                workenvId: String,
                path: String,
                includeFiles: Boolean,
            ): HostDirectoryListing = repo.listDirectories(workenvId, path, includeFiles)

            override suspend fun createDirectory(
                workenvId: String,
                parentPath: String,
                name: String,
            ): String? = repo.createDirectory(workenvId, parentPath, name)

            override suspend fun resolveDefaultDir(rawPath: String): String? =
                repo.resolveWorkDirectory("", rawPath)

            override fun privilegedIsActive(): Boolean = priv?.isActive() == true

            override suspend fun privilegedListDir(path: String, maxEntries: Int): List<PrivilegedDirItem> =
                withContext(Dispatchers.IO) {
                    val bridge = priv?.takeIf { it.isActive() } ?: error("Android 特权文件通道未就绪")
                    bridge.listDir(path, maxEntries).map { e ->
                        PrivilegedDirItem(name = e.name, isDir = e.isDirectory, size = e.sizeBytes)
                    }
                }

            override suspend fun privilegedReadBytes(path: String, maxBytes: Int): Pair<ByteArray, Long> =
                withContext(Dispatchers.IO) {
                    val bridge = priv?.takeIf { it.isActive() } ?: error("Android 特权文件通道未就绪")
                    bridge.readBytes(path, maxBytes)
                }

            override suspend fun privilegedWriteBytes(path: String, bytes: ByteArray) {
                withContext(Dispatchers.IO) {
                    val bridge = priv?.takeIf { it.isActive() } ?: error("Android 特权文件通道未就绪")
                    bridge.writeBytes(path, bytes)
                }
            }

            override suspend fun privilegedDelete(path: String): Int =
                withContext(Dispatchers.IO) {
                    val bridge = priv?.takeIf { it.isActive() } ?: error("Android 特权文件通道未就绪")
                    bridge.delete(path)
                }

            override suspend fun privilegedMove(sourcePath: String, destPath: String) {
                withContext(Dispatchers.IO) {
                    val bridge = priv?.takeIf { it.isActive() } ?: error("Android 特权文件通道未就绪")
                    bridge.move(sourcePath, destPath)
                }
            }
        }
    }

    private fun findFirstInstalledEnvId(engine: WorkEnvEngine): String? {
        val dirs = engine.store.envsDir().listFiles { f -> f.isDirectory } ?: return null
        return dirs
            .sortedBy { it.name }
            .firstOrNull { dir -> RootfsDoctor.check(dir) is LinuxEnvStatus.Installed }
            ?.name
    }
}
