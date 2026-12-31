package com.mine.mio.core.container.env

import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.model.ContainerFileText
import com.mine.mio.core.model.text.TextEncoding
import com.mine.mio.core.model.text.WindowedTextSource
import com.mine.mio.core.container.runtime.ShellResult
import com.mine.mio.core.container.process.ShellLaunchSpec
import java.io.File

// 容器/宿主机执行环境访问形态（平台内部策略，不进入跨端 Container 线协议）
enum class ContainerAccessMode {
    ANDROID_PROOT,
    HOST_SANDBOX,
    HOST_DIRECT,
}

// 统一路径解析结果：文件八件套与工作区上下文共用，屏蔽容器挂载与宿主机路径差异
data class ResolvedPath(
    val root: File,
    val rel: String,
    val prefix: String,
    val skills: Boolean = false,
)

// ① 路径策略端口：按环境形态（容器挂载树 vs 宿主机真实目录/盘符）分流路径解析与目录校验
interface EnvironmentPathPolicy {
    val defaultCwd: String
    fun isExplicit(raw: String): Boolean
    fun resolve(cwd: String, raw: String): ResolvedPath
    fun directory(raw: String): Pair<String, File>?
    fun target(path: ResolvedPath): File?
    fun prefix(entry: ContainerFileEntry, resolved: ResolvedPath): ContainerFileEntry
    fun resolveShellCwd(cwd: String, cwdFile: File?, raw: String?): Pair<String, File?>
}

// 用户侧文件浏览视图端口（ContainerFileRepository 底层分流：容器根视图 vs 宿主机目录视图）
interface EnvironmentRootView {
    fun list(relPath: String, maxEntries: Int): List<ContainerFileEntry>
    fun exportTo(relPath: String, dest: File): Boolean
    fun readText(relPath: String, maxBytes: Int): ContainerFileText
    fun openWindowed(relPath: String): WindowedTextSource
    fun importBytes(relDir: String, name: String, bytes: ByteArray): String
    fun createEntry(relDir: String, name: String, isDirectory: Boolean): String
    fun delete(relPath: String): Int
    fun writeText(relPath: String, content: String, encoding: TextEncoding = TextEncoding.Utf8)
}

// Shell 执行目标：auto 按平台与配置默认轨分流；native 应用/宿主机原生；container 容器；adb Shizuku (uid 2000)；root 超级用户 (uid 0)
enum class ShellTarget(val wire: String) {
    AUTO("auto"),
    NATIVE("native"),
    CONTAINER("container"),
    ADB("adb"),
    ROOT("root");

    companion object {
        fun parse(raw: String?): ShellTarget? = when (raw?.trim()?.lowercase()) {
            null, "", "auto" -> AUTO
            "native" -> NATIVE
            "container" -> CONTAINER
            "adb" -> ADB
            "root" -> ROOT
            else -> null
        }
    }
}

// ② 命令执行请求与后端端口：同步 Shell 与后台作业统一走此端口分流
data class ShellExecRequest(
    val envId: String,
    val command: String,
    val cwd: String,
    val cwdFile: File?,
    val timeoutMs: Long,
    val workspaceDir: File,
    val externalDir: File?,
    val skillsDir: File?,
    val allowHostDirect: Boolean = false,
    val target: ShellTarget = ShellTarget.AUTO,
    val stdin: String? = null,
    val extraEnv: Map<String, String> = emptyMap(),
)

interface ShellBackend {
    val id: String
    val shellDisplayName: String
    val supportsContainer: Boolean
    fun isAvailable(envId: String): Boolean
    suspend fun execute(request: ShellExecRequest): ShellResult
    // 产出底层直写日志启动规格；返回 null 时回退 execute 单发路径（供纯假件单测兼容）。
    fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec? = null
    fun shutdown() = Unit
}

// ③ 二进制定位端口：Android 查 nativeLibraryDir lib*.so，桌面/服务器查系统 PATH
interface HostBinaryLocator {
    fun locate(tool: String): File?
    val ripgrep: File? get() = locate("rg")
    val toybox: File? get() = null
}

// ④ 宿主机存储与授权网关端口：Android 查全文件访问权限，桌面/服务器直接按目录能力判定
interface HostStorageGateway {
    fun isHostAccessGranted(): Boolean
    fun defaultSharedRoot(): File?
    fun deniedReason(): String
}

// ⑤ Android 三层特权网关端口（纯 JVM 契约）：由 core:container-android 实现并注入
interface HostPrivilegeGateway {
    fun configuredTier(): AndroidPrivilegeTier
    fun defaultShellTrack(): AndroidPrivilegeTier
    fun effectiveTier(): AndroidPrivilegeTier
    fun isAdbReady(): Boolean
    fun isRootReady(): Boolean
    fun currentStatus(): AndroidPrivilegeStatus
}

// 当前环境的自描述快照：供工具描述、审批文案与 {{executionEnvironment}} 宏动态消费
data class EnvironmentDescriptor(
    val osName: String,
    val shellName: String,
    val kind: ContainerAccessMode,
    val defaultCwd: String,
    val supportsContainer: Boolean,
    val exposeNativeShell: Boolean,
    val rootHint: String,
    val shellToolSummary: String,
    val bgToolSummary: String,
)

// 平台级工作环境档案：宿主装配期注入一次，通过声明式 behavior 策略槽承载全部 OS 差异，公共核零 OS 字符串分支。
data class PlatformContainerProfile(
    val osName: String,
    val abi: String,
    val defaultKind: ContainerAccessMode,
    val supportsContainer: Boolean,
    val exposeSeparateNativeShell: Boolean,
    val nativeShellBinary: String = "/system/bin/sh",
    val behavior: ContainerPlatformBehavior = PosixContainerBehavior,
) {
    val hasBackgroundDaemonReclaimWarning: Boolean
        get() = behavior.hasBackgroundDaemonReclaimWarning

    fun resolveHostRoots(ctx: HostRootsContext): HostRootsResolution =
        behavior.resolveHostRoots(ctx)

    fun hostQuickRoots(ctx: HostQuickRootsContext): List<HostDirectoryRoot> =
        behavior.hostQuickRoots(ctx)

    fun workspaceHostAccessGranted(hostStorageGranted: Boolean): Boolean =
        behavior.workspaceHostAccessGranted(hostStorageGranted)

    fun storagePermissionHint(hostStorageGranted: Boolean, forWorkspace: Boolean): String? =
        behavior.storagePermissionHint(hostStorageGranted, forWorkspace)

    fun candidateBinaryNames(tool: String, pathExtEnv: String? = null): List<String> =
        behavior.candidateBinaryNames(tool, pathExtEnv)

    fun isExecutableBinary(file: File): Boolean =
        behavior.isExecutableBinary(file)

    fun defaultDescriptor(defaultCwd: String): EnvironmentDescriptor =
        behavior.defaultDescriptor(this, defaultCwd)

    companion object {
        fun android(
            abi: String = "arm64-v8a",
            behavior: ContainerPlatformBehavior = AndroidContainerBehavior,
        ): PlatformContainerProfile = PlatformContainerProfile(
            osName = "Android",
            abi = abi,
            defaultKind = ContainerAccessMode.ANDROID_PROOT,
            supportsContainer = true,
            exposeSeparateNativeShell = false,
            nativeShellBinary = "/system/bin/sh",
            behavior = behavior,
        )

        fun windows(
            abi: String = System.getProperty("os.arch").orEmpty().ifBlank { "unknown" },
            defaultKind: ContainerAccessMode = ContainerAccessMode.HOST_SANDBOX,
            supportsContainer: Boolean = true,
            behavior: ContainerPlatformBehavior = WindowsContainerBehavior,
        ): PlatformContainerProfile = PlatformContainerProfile(
            osName = "Windows",
            abi = abi,
            defaultKind = defaultKind,
            supportsContainer = supportsContainer,
            exposeSeparateNativeShell = false,
            nativeShellBinary = "cmd.exe",
            behavior = behavior,
        )

        fun posix(
            osName: String = "Linux",
            abi: String = System.getProperty("os.arch").orEmpty().ifBlank { "unknown" },
            defaultKind: ContainerAccessMode = ContainerAccessMode.HOST_SANDBOX,
            supportsContainer: Boolean = true,
            behavior: ContainerPlatformBehavior = PosixContainerBehavior,
        ): PlatformContainerProfile = PlatformContainerProfile(
            osName = osName.ifBlank { "Linux" },
            abi = abi,
            defaultKind = defaultKind,
            supportsContainer = supportsContainer,
            exposeSeparateNativeShell = false,
            nativeShellBinary = "/bin/sh",
            behavior = behavior,
        )

        fun forPlatform(
            platform: HostPlatform,
            abi: String = System.getProperty("os.arch").orEmpty().ifBlank { "unknown" },
            defaultKind: ContainerAccessMode = if (platform.isAndroid) ContainerAccessMode.ANDROID_PROOT else ContainerAccessMode.HOST_SANDBOX,
            supportsContainer: Boolean = true,
        ): PlatformContainerProfile = when (platform) {
            HostPlatform.ANDROID -> android(abi = abi).copy(
                defaultKind = defaultKind,
                supportsContainer = supportsContainer,
            )
            HostPlatform.WINDOWS -> windows(
                abi = abi,
                defaultKind = defaultKind,
                supportsContainer = supportsContainer,
            )
            HostPlatform.LINUX -> posix(
                osName = platform.displayName,
                abi = abi,
                defaultKind = defaultKind,
                supportsContainer = supportsContainer,
            )
        }

        // 按真实宿主 JVM 环境推导工作环境档案，取代纯 JVM 层写死 Android 默认值。
        fun forCurrentHost(
            abi: String = System.getProperty("os.arch").orEmpty().ifBlank { "unknown" },
            osName: String = System.getProperty("os.name").orEmpty(),
            javaVmName: String = System.getProperty("java.vm.name").orEmpty(),
        ): PlatformContainerProfile = when (HostPlatform.detectJvm(osName = osName, vmName = javaVmName, runtimeName = osName)) {
            HostPlatform.ANDROID -> android(abi = abi)
            HostPlatform.WINDOWS -> windows(abi = abi)
            HostPlatform.LINUX -> posix(osName = osName.ifBlank { "Linux" }, abi = abi)
        }
    }
}
