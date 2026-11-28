package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.WorkEnvEngine
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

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

// 纯 JVM 宿主机 WorkEnv 工厂（Windows / Linux 服务端与桌面端直接调用，零 Android 依赖）
object HostWorkEnvFactory {

    fun create(
        baseDir: File,
        skillsDir: File? = null,
        jobsDir: File = File(baseDir, "jobs"),
        bundledBinDir: File? = null,
        defaultDirectAccess: Boolean = false,
        preferredShell: File? = null,
        optionalContainerBackend: ShellBackend? = null,
    ): WorkEnvEngine {
        val osName = System.getProperty("os.name").orEmpty().ifBlank { "Linux" }
        val arch = System.getProperty("os.arch").orEmpty().ifBlank { "unknown" }
        val isWindows = osName.startsWith("Windows", ignoreCase = true)
        val locator = SystemPathBinaryLocator(bundledBinDir = bundledBinDir, isWindows = isWindows)
        val nativeShellBackend: ShellBackend = if (isWindows) {
            WindowsHostShellBackend(locator = locator, preferredShell = preferredShell)
        } else {
            LinuxHostShellBackend(locator = locator, preferredShell = preferredShell)
        }
        val profile = PlatformWorkEnvProfile(
            osName = if (isWindows) "Windows" else osName,
            abi = arch,
            defaultKind = if (defaultDirectAccess) WorkEnvKind.HOST_DIRECT else WorkEnvKind.HOST_SANDBOX,
            supportsContainer = optionalContainerBackend != null,
            exposeSeparateNativeShell = false,
        )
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
            containerShellBackendOverride = optionalContainerBackend,
            preferContainerWhenAvailable = false,
            platformProfile = profile,
            symlinker = { target, link -> Files.createSymbolicLink(Path.of(link), Path.of(target)) },
        )
    }
}
