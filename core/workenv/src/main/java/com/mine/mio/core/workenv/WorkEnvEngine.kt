package com.mine.mio.core.workenv

import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.DEFAULT_WORKSPACE_CWD
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.WorkEnvExtension
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.env.AndroidNativeShellBackend
import com.mine.mio.core.workenv.env.EnvironmentDescriptor
import com.mine.mio.core.workenv.env.EnvironmentPathPolicy
import com.mine.mio.core.workenv.env.HostBinaryLocator
import com.mine.mio.core.workenv.env.HostDirectoryPathPolicy
import com.mine.mio.core.workenv.env.HostPrivilegeGateway
import com.mine.mio.core.workenv.env.HostStorageGateway
import com.mine.mio.core.workenv.env.PlatformWorkEnvProfile
import com.mine.mio.core.workenv.env.PrivilegedFileBridge
import com.mine.mio.core.workenv.env.ProotShellBackend
import com.mine.mio.core.workenv.env.ShellBackend
import com.mine.mio.core.workenv.env.ShellBackendRouter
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
import com.mine.mio.core.workenv.process.ProcessSessionManager
import com.mine.mio.core.workenv.process.PtyProcessProvider
import com.mine.mio.core.workenv.store.WorkEnvStore
import com.mine.mio.core.workenv.store.WorkspaceStore
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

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
    private val adbShellBackendOverride: ShellBackend? = null,
    private val rootShellBackendOverride: ShellBackend? = null,
    val privilegeGateway: HostPrivilegeGateway? = null,
    val privilegedFileBridge: PrivilegedFileBridge? = null,
    private val preferContainerWhenAvailable: Boolean = false,
    val platformProfile: PlatformWorkEnvProfile = PlatformWorkEnvProfile.forCurrentHost(abi = abiProvider()),
    private val symlinker: (target: String, link: String) -> Unit = { t, l ->
        Files.createSymbolicLink(Paths.get(l), Paths.get(t))
    },
    val ptyProvider: PtyProcessProvider? = null,
    // 默认用户工作目录提供者（与存放元数据的 baseDir 拆开：Linux/Windows 落用户目录，Android 授权后落 /storage/emulated/0/Mio）
    private val defaultWorkingDirProvider: (() -> File?)? = null,
) {

    init {
        baseDir.mkdirs()
    }

    val store: WorkEnvStore = WorkEnvStore(baseDir)

    val workspaceStore: WorkspaceStore = WorkspaceStore(baseDir) { defaultNativeDir }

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
                if (spec == null) "未适配（本机 ABI 无可用容器）" else "${spec.displayName}（按工作环境安装）"
            }
        },
        osName = platformProfile.osName,
        shellNameProvider = { shellRouter.nativeBackend.shellDisplayName },
        supportsContainer = platformProfile.supportsContainer,
        shellAvailableProvider = (nativeShellBackendOverride ?: shellBackendOverride)?.let { backend ->
            { backend.isAvailable("") }
        },
    )

    val search: SearchEngines = SearchEngines(RipgrepRunner { binaryLocator.ripgrep }, privilegedFileBridge)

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
                    envId.isNotBlank() &&
                        binaryLocator.locate(CapabilityProbe.PROOT_EXEC_TOOL)?.canExecute() == true &&
                        binaryLocator.locate(CapabilityProbe.PROOT_LOADER_TOOL)?.canExecute() == true &&
                        store.envDirFor(envId)?.let { RootfsDoctor.check(it) is LinuxEnvStatus.Installed } == true
                },
            )
        } else {
            null
        }
        ShellBackendRouter(
            nativeBackend = native,
            containerBackend = container,
            adbBackend = adbShellBackendOverride,
            rootBackend = rootShellBackendOverride,
            preferContainerWhenAvailable = preferContainerWhenAvailable,
            privilegeGateway = privilegeGateway,
        )
    }

    // 统一命令执行后端入口（兼容既有直接调用）
    val shellBackend: ShellBackend get() = shellRouter

    // 统一受管终端进程管理器（前台超时自动转后台、直写 jobs/<id>.log、实时读与 stdin 交互）
    val processes: ProcessSessionManager by lazy { ProcessSessionManager(jobsDir = jobsDir) }

    fun rootFor(envId: String): File? = store.filesDirFor(envId)

    fun envDirFor(envId: String): File? = store.envDirFor(envId)

    // 应用私有默认工作目录（无外部存储授权或纯单测回退使用）
    val privateDefaultDir: File get() = File(baseDir, "default").apply { mkdirs() }

    // 未绑定工作区时的默认用户工作目录（优先走平台用户目录/显式 --workspace-dir，回退私有默认目录）
    val defaultNativeDir: File
        get() {
            val candidate = runCatching { defaultWorkingDirProvider?.invoke() }.getOrNull()
            if (candidate != null) {
                runCatching { candidate.mkdirs() }
                if (candidate.isDirectory && candidate.canRead()) return candidate.canonicalFile
            }
            return privateDefaultDir
        }

    internal fun isHostStorageGranted(): Boolean = storageGateway?.isHostAccessGranted() ?: allFilesGranted()

    internal fun defaultSharedStorageRoot(): File? = storageGateway?.defaultSharedRoot() ?: sharedRoot()

    fun defaultNativeRoots(): Roots = buildHostRoots(defaultNativeDir)

    fun workspaceRoots(workspaceId: String): Roots? {
        if (workspaceId.isBlank()) return defaultNativeRoots()
        val ws = workspaceStore.getById(workspaceId) ?: return null
        val target = File(ws.path)
        if (ws.id == WorkspaceStore.DEFAULT_WORKSPACE_ID && !target.exists()) {
            runCatching { target.mkdirs() }
        }
        val dir = runCatching { target.canonicalFile }.getOrDefault(target)
        if (!dir.isDirectory || !dir.canRead()) return null
        return buildHostRoots(dir)
    }

    // 统一会话目录根解析：优先走工作区（Workspace）；仅在无 workspaceId 时兼容仅设 workenvId 的单测路径。
    fun resolveSessionRoots(workspaceId: String, workenvId: String): Roots? = when {
        workspaceId.isNotBlank() -> workspaceRoots(workspaceId)
        workenvId.isNotBlank() -> roots(workenvId)
        else -> defaultNativeRoots()
    }

    private fun buildHostRoots(dir: File): Roots {
        val hostAccess = isHostStorageGranted()
        val shared = defaultSharedStorageRoot()?.takeIf { it.isDirectory && it.canRead() }
        val isAndroid = platformProfile.osName.equals("Android", ignoreCase = true)
        val tier = if (isAndroid) privilegeGateway?.effectiveTier() ?: AndroidPrivilegeTier.STANDARD else AndroidPrivilegeTier.STANDARD
        val allowDirect = (!isAndroid && platformProfile.defaultKind == WorkEnvKind.HOST_DIRECT && hostAccess) ||
            (isAndroid && tier == AndroidPrivilegeTier.ROOT)
        val extraRoots = if (isAndroid) {
            buildList {
                if (hostAccess) {
                    shared?.let(::add)
                    add(privateDefaultDir.canonicalFile)
                }
                if (tier.atLeast(AndroidPrivilegeTier.ADB)) {
                    add(File("/data/local/tmp"))
                    (shared ?: defaultSharedStorageRoot())?.let { ext ->
                        add(File(ext, "Android/data"))
                        add(File(ext, "Android/obb"))
                    }
                }
            }
        } else {
            emptyList()
        }
        val kind = if (allowDirect || (isAndroid && ((hostAccess && shared != null) || tier.atLeast(AndroidPrivilegeTier.ADB)))) {
            WorkEnvKind.HOST_DIRECT
        } else {
            WorkEnvKind.HOST_SANDBOX
        }
        val policy = HostDirectoryPathPolicy(
            rootDir = dir,
            skillsDir = skillsDir,
            allowHostDirect = allowDirect,
            additionalAllowedRoots = extraRoots,
            privilegedBridge = privilegedFileBridge,
        )
        val external = if (hostAccess) shared else null
        return Roots(
            kind = kind,
            workspace = dir,
            external = external,
            externalError = null,
            extension = WorkEnvExtension(global = allowDirect || (isAndroid && hostAccess), nativeShell = true),
            paths = policy,
            descriptor = platformProfile.defaultDescriptor(policy.defaultCwd),
        )
    }

    fun defaultDescriptor(): EnvironmentDescriptor =
        platformProfile.defaultDescriptor(defaultNativeRoots().paths.defaultCwd)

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
        val workspace = store.filesDirFor(envId) ?: return null
        val hostAccess = isHostStorageGranted()
        val shared = defaultSharedStorageRoot()?.takeIf { it.isDirectory && it.canRead() }
        val deniedText = storageGateway?.deniedReason() ?: "全文件访问未获授权"
        val isAndroid = platformProfile.osName.equals("Android", ignoreCase = true)
        val tier = if (isAndroid) privilegeGateway?.effectiveTier() ?: AndroidPrivilegeTier.STANDARD else AndroidPrivilegeTier.STANDARD

        // 不再设工作区级拓展开关：原生 Shell 默认常开，共享存储权限直接跟随系统全文件授权与平台特权档。
        val grantedShared = if (hostAccess) shared else null
        val allowDirect = if (isAndroid) {
            meta.kind == WorkEnvKind.HOST_DIRECT || tier == AndroidPrivilegeTier.ROOT
        } else {
            meta.kind == WorkEnvKind.HOST_DIRECT || hostAccess
        }
        val extraRoots = if (isAndroid) {
            buildList {
                if (hostAccess) {
                    grantedShared?.let(::add)
                    add(privateDefaultDir.canonicalFile)
                }
                if (tier.atLeast(AndroidPrivilegeTier.ADB)) {
                    add(File("/data/local/tmp"))
                    (grantedShared ?: defaultSharedStorageRoot())?.let { ext ->
                        add(File(ext, "Android/data"))
                        add(File(ext, "Android/obb"))
                    }
                }
            }
        } else {
            emptyList()
        }
        val effectiveKind = when {
            allowDirect -> WorkEnvKind.HOST_DIRECT
            isAndroid && (grantedShared != null || tier.atLeast(AndroidPrivilegeTier.ADB)) -> WorkEnvKind.HOST_DIRECT
            else -> WorkEnvKind.HOST_SANDBOX
        }
        val externalError = if (isAndroid) {
            when {
                !hostAccess -> deniedText
                shared == null -> "共享存储不可用"
                else -> null
            }
        } else {
            null
        }
        val policy = HostDirectoryPathPolicy(
            rootDir = workspace,
            skillsDir = skillsDir,
            allowHostDirect = allowDirect,
            additionalAllowedRoots = extraRoots,
            externalDir = if (isAndroid) grantedShared else null,
            externalError = externalError,
            privilegedBridge = privilegedFileBridge,
        )
        val external = if (isAndroid) grantedShared else if (allowDirect) shared else null
        return Roots(
            kind = effectiveKind,
            workspace = workspace,
            external = external,
            externalError = externalError,
            extension = WorkEnvExtension(global = if (isAndroid) hostAccess else allowDirect, nativeShell = true),
            paths = policy,
            descriptor = platformProfile.copy(defaultKind = effectiveKind).defaultDescriptor(policy.defaultCwd),
        )
    }
}
