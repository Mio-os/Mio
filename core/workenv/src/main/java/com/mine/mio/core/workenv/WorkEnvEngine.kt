package com.mine.mio.core.workenv

import com.mine.mio.core.model.DEFAULT_WORKSPACE_CWD
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.WorkEnvExtension
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.env.AndroidNativeShellBackend
import com.mine.mio.core.workenv.env.ContainerMountPathPolicy
import com.mine.mio.core.workenv.env.EnvironmentDescriptor
import com.mine.mio.core.workenv.env.EnvironmentPathPolicy
import com.mine.mio.core.workenv.env.HostBinaryLocator
import com.mine.mio.core.workenv.env.HostDirectoryPathPolicy
import com.mine.mio.core.workenv.env.HostStorageGateway
import com.mine.mio.core.workenv.env.PlatformWorkEnvProfile
import com.mine.mio.core.workenv.env.ProotShellBackend
import com.mine.mio.core.workenv.env.ShellBackend
import com.mine.mio.core.workenv.env.ShellBackendRouter
import com.mine.mio.core.workenv.filecore.RootResolver
import com.mine.mio.core.workenv.linuxenv.BackgroundJobRegistry
import com.mine.mio.core.workenv.linuxenv.LinuxEnvRepositoryImpl
import com.mine.mio.core.workenv.linuxenv.RootfsDoctor
import com.mine.mio.core.workenv.linuxenv.RootfsImageSpec
import com.mine.mio.core.workenv.linuxenv.RootfsInstaller
import com.mine.mio.core.workenv.linuxenv.RootfsRegistry
import com.mine.mio.core.workenv.linuxenv.ShellExecutor
import com.mine.mio.core.workenv.probe.BinaryLocator
import com.mine.mio.core.workenv.probe.CapabilityProbe
import com.mine.mio.core.workenv.probe.RipgrepRunner
import com.mine.mio.core.workenv.probe.SearchEngines
import com.mine.mio.core.workenv.store.WorkEnvStore
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

// 跨平台 WorkEnv 执行环境门面（纯 JVM，零 Android 依赖）：
// 通过 HostBinaryLocator / HostStorageGateway / ShellBackend / EnvironmentPathPolicy 四组端口分流平台差异。
class WorkEnvEngine(
    val baseDir: File,
    nativeLibraryDir: File,
    private val abiProvider: () -> String = { System.getProperty("os.arch").orEmpty().ifBlank { "unknown" } },
    private val allFilesGranted: () -> Boolean = { false },
    private val sharedRoot: () -> File? = { null },
    val skillsDir: File? = null,
    internal val jobsDir: File = baseDir.resolve("jobs"),
    val binaryLocator: HostBinaryLocator = BinaryLocator(nativeLibraryDir),
    private val storageGateway: HostStorageGateway? = null,
    private val shellBackendOverride: ShellBackend? = null,
    private val nativeShellBackendOverride: ShellBackend? = null,
    private val containerShellBackendOverride: ShellBackend? = null,
    private val preferContainerWhenAvailable: Boolean = false,
    val platformProfile: PlatformWorkEnvProfile = PlatformWorkEnvProfile(
        osName = System.getProperty("os.name").orEmpty().ifBlank { "Android" },
        abi = abiProvider(),
        defaultKind = WorkEnvKind.ANDROID_PROOT,
        supportsContainer = true,
        exposeSeparateNativeShell = false,
    ),
    private val symlinker: (target: String, link: String) -> Unit = { t, l ->
        Files.createSymbolicLink(Path.of(l), Path.of(t))
    },
) {

    init {
        baseDir.mkdirs()
    }

    val store: WorkEnvStore = WorkEnvStore(baseDir)

    private fun specForAbi(): RootfsImageSpec? = RootfsRegistry.specFor(abiProvider())

    private val rootfsInstaller by lazy {
        RootfsInstaller(store = store, abiProvider = abiProvider)
    }

    // 保留 BinaryLocator 兼容引用（仅 Android nativeLibraryDir 形态）；跨平台统一用 binaryLocator
    val locator: BinaryLocator = binaryLocator as? BinaryLocator ?: BinaryLocator(nativeLibraryDir)

    val probe: CapabilityProbe = CapabilityProbe(
        locator = binaryLocator,
        abiProvider = abiProvider,
        rootfsStatusProvider = {
            if (!platformProfile.supportsContainer) {
                ""
            } else {
                val spec = specForAbi()
                if (spec == null) "未适配（本机 ABI 无可用容器）" else "${spec.displayName}（按工作区安装）"
            }
        },
        osName = platformProfile.osName,
        shellNameProvider = { shellRouter.nativeBackend.shellDisplayName },
        supportsContainer = platformProfile.supportsContainer,
        shellAvailableProvider = (nativeShellBackendOverride ?: shellBackendOverride)?.let { backend ->
            { backend.isAvailable("") }
        },
    )

    val search: SearchEngines = SearchEngines(RipgrepRunner(binaryLocator.ripgrep))

    val linuxEnv: LinuxEnvRepositoryImpl by lazy { LinuxEnvRepositoryImpl(rootfsInstaller) }

    // 兼容既有的 proot ShellExecutor（Android 容器后端委托此实例）
    val shell: ShellExecutor by lazy {
        ShellExecutor(
            baseDir = baseDir,
            locator = locator,
            store = store,
            abiProvider = abiProvider,
            workspaceRoot = store::filesDirFor,
            externalRoot = { roots(it)?.external },
            skillsRoot = { skillsDir },
            symlinker = symlinker,
        )
    }

    // 双轨命令执行路由器（统一承载原生后端 + 可选容器后端，支持同会话内按 target 切换）
    val shellRouter: ShellBackendRouter by lazy {
        val native = nativeShellBackendOverride ?: shellBackendOverride ?: AndroidNativeShellBackend(
            platformProfile.nativeShellBinary,
        )
        val container = containerShellBackendOverride ?: if (platformProfile.supportsContainer) {
            ProotShellBackend(
                executor = shell,
                availability = { envId ->
                    binaryLocator.locate(CapabilityProbe.PROOT_EXEC_TOOL)?.canExecute() == true &&
                        binaryLocator.locate(CapabilityProbe.PROOT_LOADER_TOOL)?.canExecute() == true &&
                        envDirFor(envId)?.let { RootfsDoctor.check(it) is LinuxEnvStatus.Installed } == true
                },
            )
        } else {
            null
        }
        ShellBackendRouter(
            nativeBackend = native,
            containerBackend = container,
            preferContainerWhenAvailable = preferContainerWhenAvailable,
        )
    }

    // 统一命令执行后端入口（兼容既有直接调用）
    val shellBackend: ShellBackend get() = shellRouter

    val bgJobs: BackgroundJobRegistry by lazy { BackgroundJobRegistry() }

    fun rootFor(envId: String): File? = store.filesDirFor(envId)

    fun envDirFor(envId: String): File? = store.envDirFor(envId)

    // 未绑定工作区时的内置默认原生目录（三端开箱可用，免强制先建/绑工作区）
    val defaultNativeDir: File get() = File(baseDir, "default").apply { mkdirs() }

    fun defaultNativeRoots(): Roots {
        val dir = defaultNativeDir
        val hostAccess = storageGateway?.isHostAccessGranted() ?: allFilesGranted()
        val shared = storageGateway?.defaultSharedRoot() ?: sharedRoot()
        val allowDirect = platformProfile.defaultKind == WorkEnvKind.HOST_DIRECT && hostAccess
        val kind = if (allowDirect) WorkEnvKind.HOST_DIRECT else WorkEnvKind.HOST_SANDBOX
        val policy = HostDirectoryPathPolicy(dir, skillsDir, allowHostDirect = allowDirect)
        val external = if (hostAccess) shared?.takeIf { it.isDirectory && it.canRead() } else null
        return Roots(
            kind = kind,
            workspace = dir,
            external = external,
            externalError = null,
            extension = WorkEnvExtension(global = allowDirect),
            paths = policy,
            descriptor = platformProfile.defaultDescriptor(policy.defaultCwd),
        )
    }

    fun defaultDescriptor(): EnvironmentDescriptor =
        platformProfile.defaultDescriptor(
            if (platformProfile.defaultKind == WorkEnvKind.ANDROID_PROOT) {
                DEFAULT_WORKSPACE_CWD
            } else {
                HostDirectoryPathPolicy.normalizeDisplay(baseDir.canonicalFile)
            },
        )

    class Roots internal constructor(
        val kind: WorkEnvKind,
        val workspace: File,
        val external: File?,
        val externalError: String?,
        val extension: WorkEnvExtension,
        internal val paths: EnvironmentPathPolicy,
        val descriptor: EnvironmentDescriptor,
    )

    fun roots(envId: String): Roots? {
        val meta = store.metaFor(envId) ?: return null
        val envDir = store.envDirFor(envId) ?: return null
        val workspace = store.filesDirFor(envId) ?: return null
        val extension = meta.extension
        val hostAccess = storageGateway?.isHostAccessGranted() ?: allFilesGranted()
        val shared = storageGateway?.defaultSharedRoot() ?: sharedRoot()
        val deniedText = storageGateway?.deniedReason() ?: "全文件访问未获授权"

        if (meta.kind == WorkEnvKind.ANDROID_PROOT) {
            val granted = extension.global && hostAccess
            val external = if (granted) shared?.takeIf { it.isDirectory && it.canRead() } else null
            val error = when {
                !extension.global -> "未开启全文件访问（工作区详情 → 配置 → 工作区拓展）"
                !granted -> deniedText
                external == null -> "共享存储不可用"
                else -> null
            }
            val resolver = RootResolver(workspace, external, skillsDir, RootfsDoctor.envRootTree(envDir), File(envDir, "tmp"), error)
            val policy = ContainerMountPathPolicy(resolver)
            return Roots(
                kind = WorkEnvKind.ANDROID_PROOT,
                workspace = workspace,
                external = external,
                externalError = error,
                extension = extension,
                paths = policy,
                descriptor = platformProfile.defaultDescriptor(policy.defaultCwd),
            )
        }

        val allowDirect = meta.kind == WorkEnvKind.HOST_DIRECT || (extension.global && hostAccess)
        val policy = HostDirectoryPathPolicy(workspace, skillsDir, allowHostDirect = allowDirect)
        val external = if (allowDirect) shared?.takeIf { it.isDirectory && it.canRead() } else null
        return Roots(
            kind = meta.kind,
            workspace = workspace,
            external = external,
            externalError = null,
            extension = extension.copy(global = allowDirect),
            paths = policy,
            descriptor = platformProfile.copy(defaultKind = meta.kind).defaultDescriptor(policy.defaultCwd),
        )
    }
}
