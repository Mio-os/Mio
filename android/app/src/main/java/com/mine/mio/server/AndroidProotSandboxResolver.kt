package com.mine.mio.server

import com.mine.mio.core.container.ContainerEngine
import com.mine.mio.core.container.HostFsRepositoryImpl
import com.mine.mio.core.container.env.ShellExecRequest
import com.mine.mio.core.container.env.ShellTarget
import com.mine.mio.core.container.probe.CapabilityProbe
import com.mine.mio.core.container.runtime.RootfsDoctor
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.platform.rustcore.AndroidContainerEnvStatusResult
import com.mine.mio.platform.rustcore.AndroidHostFsDelegate
import com.mine.mio.platform.rustcore.PrivilegedDirItem
import com.mine.mio.platform.rustcore.PrivilegedExecRequest
import com.mine.mio.platform.rustcore.PrivilegedExecResult
import com.mine.mio.platform.rustcore.ProotLaunchRequest
import com.mine.mio.platform.rustcore.ProotLaunchSpecResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 供 Android 主进程 Rust 核使用的容器与宿主机解析桥：
 * - `containerCapabilities(engine)`：探测是否已安装至少一个可用 Linux 容器，决定是否上报 `linux_container.proot`；
 * - `resolveContainerRootfsDir(engine, containerId)`：仅返回已安装容器的 `rootfs/`；
 * - `resolveProotLaunchSpec(engine, req)`：
 *   - `sandboxStrict = false`（显式 `target="container"`）：强校验已绑定 `containerId`，绝不乱抓其他容器串台；
 *   - `sandboxStrict = true`（严格 OS 沙箱）：优先用绑定容器，纯工作区未绑容器时回退首个已装 PRoot 底座并剥离 `/sdcard`；
 * - `executePrivilegedShell(engine, req)`：委托 `engine.shellRouter` 执行 `adb`（Shizuku）/ `root`（su）并过授权与防变砖护栏；
 * - `createHostFsDelegate(engine)`：委托 `HostFsRepositoryImpl` 与 `engine.defaultNativeDir` 提供手机存储/特权目录根列表。
 */
internal object AndroidProotSandboxResolver {

    fun containerCapabilities(engine: ContainerEngine, @Suppress("UNUSED_PARAMETER") filesDir: File): List<String> {
        val prootBinsReady =
            engine.binaryLocator.locate(CapabilityProbe.PROOT_EXEC_TOOL)?.canExecute() == true &&
                engine.binaryLocator.locate(CapabilityProbe.PROOT_LOADER_TOOL)?.canExecute() == true
        val installedEnv = findFirstInstalledContainerId(engine) != null
        return if (prootBinsReady && installedEnv) listOf("linux_container.proot") else emptyList()
    }

    fun resolveContainerRootfsDir(engine: ContainerEngine, containerId: String): String? {
        if (containerId.isBlank()) return null
        val envDir = engine.envDirFor(containerId) ?: return null
        if (RootfsDoctor.check(envDir) !is ContainerRuntimeStatus.Installed) return null
        return RootfsDoctor.envRootTree(envDir).takeIf { it.isDirectory }?.absolutePath
    }

    fun resolveProotLaunchSpec(
        engine: ContainerEngine,
        req: ProotLaunchRequest,
    ): ProotLaunchSpecResult {
        val boundContainerId = req.containerId?.takeIf { it.isNotBlank() }
        val containerId = if (req.sandboxStrict) {
            boundContainerId
                ?: findFirstInstalledContainerId(engine)
                ?: error("手机端未安装可用的 Linux 容器，无法进入严格 PRoot 沙箱；请先到「设置 → Linux 容器」安装 Linux 容器。")
        } else {
            boundContainerId
                ?: error("当前会话未绑定 Linux 容器，请先在「绑定」页选择 Linux 容器（或使用 target=native 运行原生 Shell）。")
        }

        val sandboxDir = req.sandboxRoot.takeIf { it.isNotBlank() }?.let(::File)
            ?: engine.rootFor(containerId)
            ?: engine.privateDefaultDir
        if (!sandboxDir.exists()) {
            sandboxDir.mkdirs()
        }

        val cwdFile = req.cwd.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isAbsolute }
        val externalDir = if (req.sandboxStrict) null else engine.roots(containerId)?.external

        val spec = engine.shell.prepareAuthorizedLaunch(
            envId = containerId,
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
        engine: ContainerEngine,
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
                envId = req.containerId.orEmpty(),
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

    fun defaultShellTrack(engine: ContainerEngine): String? {
        val gw = engine.privilegeGateway ?: return null
        val effective = gw.effectiveTier()
        val desired = gw.defaultShellTrack()
        return when {
            desired == AndroidPrivilegeTier.ROOT && effective == AndroidPrivilegeTier.ROOT -> "root"
            desired.atLeast(AndroidPrivilegeTier.ADB) && effective.atLeast(AndroidPrivilegeTier.ADB) -> "adb"
            else -> null
        }
    }

    fun containerEnvStatus(engine: ContainerEngine, filesDir: File): AndroidContainerEnvStatusResult {
        val tier = when (engine.privilegeGateway?.effectiveTier()) {
            AndroidPrivilegeTier.ROOT -> "root"
            AndroidPrivilegeTier.ADB -> "adb"
            else -> "standard"
        }
        val sharedRoot = engine.grantedSharedStorageRoot()?.path
        return AndroidContainerEnvStatusResult(
            privilegeTier = tier,
            prootReady = containerCapabilities(engine, filesDir).contains("linux_container.proot"),
            allFilesGranted = !sharedRoot.isNullOrBlank(),
            sharedStorageRoot = sharedRoot,
        )
    }

    fun createHostFsDelegate(engine: ContainerEngine): AndroidHostFsDelegate {
        val hostFs = HostFsRepositoryImpl(engine)
        val priv = engine.privilegedFileBridge
        return object : AndroidHostFsDelegate {
            override fun defaultWorkspaceDir(): String = engine.defaultNativeDir.absolutePath

            override fun allowedHostRoots(): List<String> =
                listOfNotNull(engine.grantedSharedStorageRoot()?.path)

            override suspend fun browseRoots(workspaceId: String): HostDirectoryRoots =
                hostFs.browseRoots(workspaceId)

            override suspend fun listDirectories(
                workspaceId: String,
                path: String,
                includeFiles: Boolean,
            ): HostDirectoryListing = hostFs.listDirectories(workspaceId, path, includeFiles)

            override suspend fun createDirectory(
                workspaceId: String,
                parentPath: String,
                name: String,
            ): String? = hostFs.createDirectory(workspaceId, parentPath, name)

            override suspend fun resolveDefaultDir(rawPath: String): String? =
                hostFs.resolveDefaultDirectory(rawPath)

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

    private fun findFirstInstalledContainerId(engine: ContainerEngine): String? {
        val dirs = engine.store.containersDir().listFiles { f -> f.isDirectory } ?: return null
        return dirs
            .sortedBy { it.name }
            .firstOrNull { dir -> RootfsDoctor.check(dir) is ContainerRuntimeStatus.Installed }
            ?.name
    }
}
