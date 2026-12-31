package com.mine.mio.core.container

import com.mine.mio.core.model.DEFAULT_WORKSPACE_CWD
import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.ContainerExtension
import com.mine.mio.core.container.env.ContainerAccessMode
import com.mine.mio.core.container.env.AndroidNativeShellBackend
import com.mine.mio.core.container.env.EnvironmentDescriptor
import com.mine.mio.core.container.env.EnvironmentPathPolicy
import com.mine.mio.core.container.env.HostBinaryLocator
import com.mine.mio.core.container.env.HostDirectoryPathPolicy
import com.mine.mio.core.container.env.HostPrivilegeGateway
import com.mine.mio.core.container.env.HostRootsContext
import com.mine.mio.core.container.env.HostStorageGateway
import com.mine.mio.core.container.env.PlatformContainerProfile
import com.mine.mio.core.container.env.PrivilegedFileBridge
import com.mine.mio.core.container.env.ProotShellBackend
import com.mine.mio.core.container.env.ShellBackend
import com.mine.mio.core.container.env.ShellBackendRouter
import com.mine.mio.core.container.runtime.ContainerRuntimeRepositoryImpl
import com.mine.mio.core.container.runtime.RootfsDoctor
import com.mine.mio.core.container.runtime.RootfsImageSpec
import com.mine.mio.core.container.runtime.RootfsInstaller
import com.mine.mio.core.container.runtime.RootfsRegistry
import com.mine.mio.core.container.runtime.ShellExecutor
import com.mine.mio.core.container.probe.BinaryLocator
import com.mine.mio.core.container.probe.CapabilityProbe
import com.mine.mio.core.container.store.ContainerStore
import com.mine.mio.core.container.store.WorkspaceStore
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

// 跨平台 Container 执行环境门面（纯 JVM，零 Android 依赖）：
// 通过 HostBinaryLocator / HostStorageGateway / ShellBackend / EnvironmentPathPolicy 四组端口分流平台差异。
class ContainerEngine(
    val baseDir: File,
    nativeLibraryDir: File,
    private val abiProvider: () -> String = { System.getProperty("os.arch").orEmpty().ifBlank { "unknown" } },
    private val allFilesGranted: () -> Boolean = { false },
    private val sharedRoot: () -> File? = { null },
    val skillsDir: File? = null,
    internal val jobsDir: File = File(baseDir.parentFile ?: baseDir, "jobs"),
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
    val platformProfile: PlatformContainerProfile = PlatformContainerProfile.forCurrentHost(abi = abiProvider()),
    private val symlinker: (target: String, link: String) -> Unit = { t, l ->
        Files.createSymbolicLink(Paths.get(l), Paths.get(t))
    },
    // 默认用户工作目录提供者（与存放元数据的 baseDir 拆开：Android 授权后落 /storage/emulated/0/Mio）
    private val defaultWorkingDirProvider: (() -> File?)? = null,
    // 工作区元数据与私有默认目录根（filesDir/workspaces，与 Rust 1:1 对齐，严禁落入 containers/）
    val workspacesDir: File = File(baseDir.parentFile ?: baseDir, "workspaces"),
    // PRoot 辅助运行目录（bin/、tmp/，与 containers/ 物理分离，不污染容器目录）
    val runtimeDir: File = File(baseDir.parentFile ?: baseDir, "container-runtime"),
) {

    init {
        baseDir.mkdirs()
    }

    val store: ContainerStore = ContainerStore(baseDir)

    val workspaceStore: WorkspaceStore = WorkspaceStore(workspacesDir) { defaultNativeDir }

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
                if (spec == null) "未适配（本机 ABI 无可用容器）" else "${spec.displayName}（按容器独立安装）"
            }
        },
        osName = platformProfile.osName,
        shellNameProvider = { shellRouter.nativeBackend.shellDisplayName },
        supportsContainer = platformProfile.supportsContainer,
        shellAvailableProvider = (nativeShellBackendOverride ?: shellBackendOverride)?.let { backend ->
            { backend.isAvailable("") }
        },
    )

    val containerRuntime: ContainerRuntimeRepositoryImpl by lazy { ContainerRuntimeRepositoryImpl(rootfsInstaller) }

    // 兼容既有的 proot ShellExecutor（Android 容器后端委托此实例）
    val shell: ShellExecutor by lazy {
        ShellExecutor(
            runtimeDir = runtimeDir,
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
                        store.envDirFor(envId)?.let { RootfsDoctor.check(it) is ContainerRuntimeStatus.Installed } == true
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

    fun rootFor(envId: String): File? = store.filesDirFor(envId)

    fun envDirFor(envId: String): File? = store.envDirFor(envId)

    // 应用私有默认工作目录（filesDir/workspaces/default，与 Rust 1:1 对齐；无外部存储授权或纯单测回退使用）
    val privateDefaultDir: File get() = File(workspacesDir, "default").apply { mkdirs() }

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

    // 只读探测当前已授权且可读的外部共享存储根（零副作用，不创建目录）
    fun grantedSharedStorageRoot(): File? =
        if (isHostStorageGranted()) {
            defaultSharedStorageRoot()?.takeIf { it.isDirectory && it.canRead() }?.canonicalFile
        } else {
            null
        }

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

    // 统一会话目录根解析：优先走工作区（Workspace）；仅在无 workspaceId 时兼容仅设 containerId 的单测路径。
    fun resolveSessionRoots(workspaceId: String, containerId: String): Roots? = when {
        workspaceId.isNotBlank() -> workspaceRoots(workspaceId)
        containerId.isNotBlank() -> roots(containerId)
        else -> defaultNativeRoots()
    }

    private fun buildHostRoots(dir: File): Roots {
        val rawShared = defaultSharedStorageRoot()
        val resolved = platformProfile.resolveHostRoots(
            HostRootsContext(
                defaultKind = platformProfile.defaultKind,
                hostAccessGranted = isHostStorageGranted(),
                readableSharedRoot = rawShared?.takeIf { it.isDirectory && it.canRead() },
                rawSharedRoot = rawShared,
                privateDefaultDir = privateDefaultDir,
                deniedReason = storageGateway?.deniedReason() ?: "全文件访问未获授权",
                privilegeGateway = privilegeGateway,
                requestedMetaKind = null,
            ),
        )
        val policy = HostDirectoryPathPolicy(
            rootDir = dir,
            skillsDir = skillsDir,
            allowHostDirect = resolved.allowDirect,
            additionalAllowedRoots = resolved.additionalAllowedRoots,
            privilegedBridge = privilegedFileBridge,
        )
        return Roots(
            kind = resolved.kind,
            workspace = dir,
            external = resolved.externalDir,
            externalError = resolved.externalError,
            extension = ContainerExtension(global = resolved.globalExtension, nativeShell = true),
            paths = policy,
            descriptor = platformProfile.defaultDescriptor(policy.defaultCwd),
        )
    }

    fun defaultDescriptor(): EnvironmentDescriptor =
        platformProfile.defaultDescriptor(defaultNativeRoots().paths.defaultCwd)

    class Roots internal constructor(
        val kind: ContainerAccessMode,
        val workspace: File,
        val external: File?,
        val externalError: String?,
        val extension: ContainerExtension,
        internal val paths: EnvironmentPathPolicy,
        val descriptor: EnvironmentDescriptor,
    )

    fun roots(envId: String): Roots? {
        val meta = store.metaFor(envId) ?: return null
        val workspace = store.filesDirFor(envId) ?: return null
        val rawShared = defaultSharedStorageRoot()
        // 不再设工作区级拓展开关：原生 Shell 默认常开，共享存储权限直接跟随系统全文件授权与平台特权档。
        val resolved = platformProfile.resolveHostRoots(
            HostRootsContext(
                defaultKind = platformProfile.defaultKind,
                hostAccessGranted = isHostStorageGranted(),
                readableSharedRoot = rawShared?.takeIf { it.isDirectory && it.canRead() },
                rawSharedRoot = rawShared,
                privateDefaultDir = privateDefaultDir,
                deniedReason = storageGateway?.deniedReason() ?: "全文件访问未获授权",
                privilegeGateway = privilegeGateway,
                requestedMetaKind = meta.kind,
            ),
        )
        val policy = HostDirectoryPathPolicy(
            rootDir = workspace,
            skillsDir = skillsDir,
            allowHostDirect = resolved.allowDirect,
            additionalAllowedRoots = resolved.additionalAllowedRoots,
            externalDir = resolved.policyExternalDir,
            externalError = resolved.externalError,
            privilegedBridge = privilegedFileBridge,
        )
        return Roots(
            kind = resolved.kind,
            workspace = workspace,
            external = resolved.externalDir,
            externalError = resolved.externalError,
            extension = ContainerExtension(global = resolved.globalExtension, nativeShell = true),
            paths = policy,
            descriptor = platformProfile.copy(defaultKind = resolved.kind).defaultDescriptor(policy.defaultCwd),
        )
    }
}
