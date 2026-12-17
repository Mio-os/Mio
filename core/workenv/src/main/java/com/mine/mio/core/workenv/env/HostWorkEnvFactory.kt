package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.WorkEnvEngine
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

// 桌面/服务器宿主机存储网关：不依赖 Android 全文件权限弹窗，按宿主机用户目录与目录可读性直通
class DesktopHostStorageGateway(
    private val sharedRoot: () -> File? = {
        System.getProperty("user.home")?.let(::File)?.takeIf { it.isDirectory }
    },
) : HostStorageGateway {
    override fun isHostAccessGranted(): Boolean = true
    override fun defaultSharedRoot(): File? = sharedRoot()
    override fun deniedReason(): String = "宿主机目录不可访问"
}

// 纯 JVM 宿主机 WorkEnv 工厂（Windows / Linux 服务端与桌面端直接调用，零 Android 依赖）：
// 按统一 HostPlatform 分流原生 Shell 与路径策略，并优先从 bundledBinDir 解析自托管工具（如 rg）。
object HostWorkEnvFactory {

    fun create(
        baseDir: File,
        skillsDir: File? = null,
        jobsDir: File = File(baseDir, "jobs"),
        bundledBinDir: File? = null,
        defaultDirectAccess: Boolean = false,
        preferredShell: File? = null,
        optionalContainerBackend: ShellBackend? = null,
        platform: HostPlatform = HostPlatform.detectJvm(),
        defaultWorkingDir: File? = null,
    ): WorkEnvEngine {
        val arch = System.getProperty("os.arch").orEmpty().ifBlank { "unknown" }
        val defaultKind = if (defaultDirectAccess) WorkEnvKind.HOST_DIRECT else WorkEnvKind.HOST_SANDBOX
        val baseProfile = PlatformWorkEnvProfile.forPlatform(
            platform = platform,
            abi = arch,
            defaultKind = defaultKind,
            supportsContainer = false,
        )
        val locator = SystemPathBinaryLocator(bundledBinDir = bundledBinDir, platformProfile = baseProfile)
        val nativeShellBackend: ShellBackend = if (platform.isWindows) {
            WindowsHostShellBackend(locator = locator, preferredShell = preferredShell)
        } else {
            LinuxHostShellBackend(locator = locator, preferredShell = preferredShell)
        }
        val containerBackend: ShellBackend? = optionalContainerBackend
            ?: com.mine.mio.core.workenv.sandbox.DesktopSandboxFactory.create(platform, nativeShellBackend, locator)
        val profile = baseProfile.copy(supportsContainer = containerBackend != null)
        val resolvedDefaultWorkingDir: () -> File? = {
            resolveDefaultWorkingDir(platform, baseDir, defaultWorkingDir, defaultDirectAccess)
        }
        return WorkEnvEngine(
            baseDir = baseDir,
            nativeLibraryDir = bundledBinDir ?: File(baseDir, "bin"),
            abiProvider = { arch },
            allFilesGranted = { true },
            sharedRoot = { DesktopHostStorageGateway().defaultSharedRoot() },
            skillsDir = skillsDir,
            jobsDir = jobsDir,
            binaryLocator = locator,
            storageGateway = DesktopHostStorageGateway(),
            nativeShellBackendOverride = nativeShellBackend,
            containerShellBackendOverride = containerBackend,
            preferContainerWhenAvailable = false,
            platformProfile = profile,
            symlinker = { target, link -> Files.createSymbolicLink(Paths.get(link), Paths.get(target)) },
            defaultWorkingDirProvider = resolvedDefaultWorkingDir,
        )
    }

    // 推导宿主机默认用户工作目录（避免落进 /var/lib/...、/opt/... 或内部 AppData）：
    // 1. 显式传入 defaultWorkingDir（如 --workspace-dir）优先；
    // 2. 开启宿主机直通时：Windows → %USERPROFILE%/MioWorkspace，Linux → $HOME/workspace；
    // 3. 沙箱模式回退 baseDir/default 保持隔离。
    internal fun resolveDefaultWorkingDir(
        platform: HostPlatform,
        baseDir: File,
        explicit: File?,
        directAccess: Boolean,
    ): File {
        if (explicit != null) return explicit.absoluteFile
        if (!directAccess) return File(baseDir, "default")
        val home = System.getProperty("user.home")?.takeIf { it.isNotBlank() }?.let(::File)
            ?.takeIf { it.isDirectory && it.canWrite() }
        if (home != null) {
            val childName = if (platform.isWindows) "MioWorkspace" else "workspace"
            return File(home, childName)
        }
        return File(baseDir, "default")
    }
}
