package com.mine.minechat.core.workenv

import android.content.Context
import com.mine.minechat.core.model.WorkEnvExtension
import com.mine.minechat.core.workenv.linuxenv.BackgroundJobRegistry
import com.mine.minechat.core.workenv.linuxenv.LinuxEnvRepositoryImpl
import com.mine.minechat.core.workenv.linuxenv.RootfsImageSpec
import com.mine.minechat.core.workenv.linuxenv.RootfsDoctor
import com.mine.minechat.core.workenv.linuxenv.RootfsInstaller
import com.mine.minechat.core.workenv.linuxenv.RootfsRegistry
import com.mine.minechat.core.workenv.linuxenv.ShellExecutor
import com.mine.minechat.core.workenv.filecore.RootResolver
import com.mine.minechat.core.workenv.probe.BinaryLocator
import com.mine.minechat.core.workenv.probe.CapabilityProbe
import com.mine.minechat.core.workenv.probe.ExternalStorageAccess
import com.mine.minechat.core.workenv.probe.RipgrepRunner
import com.mine.minechat.core.workenv.probe.SearchEngines
import com.mine.minechat.core.workenv.store.WorkEnvStore
import java.io.File

// WorkEnv 引擎门面（模块对 app DI 的唯一执行件）：目录树 envs/<id>/{meta.json, files/, rootfs/}；
// AI 工具与用户侧 UI 共用同一 PathGuard 与限额，容器与工作区 1:1 同生共死。
class WorkEnvEngine(
    val baseDir: File,
    nativeLibraryDir: File,
    private val abiProvider: () -> String = { android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown" },
    // 全文件访问是否已授权（每次现查，用户可撤销）
    private val allFilesGranted: () -> Boolean = { false },
    // 共享存储根（/storage/emulated/0）
    private val sharedRoot: () -> File? = { null },
    // 全局技能根（filesDir/skills）：跨工作区共享的 AI 可读可写资产目录；null = 技能根不可用
    val skillsDir: File? = null,
    internal val jobsDir: File = baseDir.resolve("jobs"),
) {

    constructor(context: Context) : this(
        baseDir = File(context.filesDir, BASE_DIR_NAME),
        nativeLibraryDir = File(context.applicationInfo.nativeLibraryDir),
        allFilesGranted = { ExternalStorageAccess.isGranted(context) },
        sharedRoot = { ExternalStorageAccess.sharedRoot() },
        skillsDir = File(context.filesDir, "skills"),
        jobsDir = File(context.filesDir, "jobs"),
    )

    init {
        // 根目录兜底（写盘前置）
        baseDir.mkdirs()
    }

    val store: WorkEnvStore = WorkEnvStore(baseDir)
    val changes by lazy {
        com.mine.minechat.core.workenv.changes.WorkspaceChangeHistory(
            File(baseDir.parentFile, "workenv-change-history"), ::rootFor, { store.getById(it)?.name },
        )
    }

    // 本机 ABI → 可用容器镜像（唯一镜像源 = 内置官方条目）
    private fun specForAbi(): RootfsImageSpec? = RootfsRegistry.specFor(abiProvider())

    // 容器安装器（按工作区实例；惰性构建避免启动期触盘）
    private val rootfsInstaller by lazy {
        RootfsInstaller(
            store = store,
            abiProvider = abiProvider,
        )
    }

    val locator: BinaryLocator = BinaryLocator(nativeLibraryDir)
    val probe: CapabilityProbe = CapabilityProbe(
        locator,
        abiProvider,
        busyboxLinkDir = File(baseDir, "bin"),
        prootTmpDir = File(baseDir, "tmp"),
        rootfsStatusProvider = {
            // 能力档案行 = 本机可用镜像的说明（全局无「已装」概念）
            val spec = specForAbi()
            if (spec == null) "未适配（本机 ABI 无可用容器）" else "${spec.displayName}（按工作区安装）"
        },
    )
    val search: SearchEngines = SearchEngines(RipgrepRunner(locator.ripgrep))

    // 容器门面（LinuxEnvRepository 实现，按 envId 操作；惰性构建）
    val linuxEnv: LinuxEnvRepositoryImpl by lazy { LinuxEnvRepositoryImpl(rootfsInstaller) }

    // 执行链门面（shell 只走 proot 容器；前置不过抛可读消息；惰性构建）
    val shell: ShellExecutor by lazy {
        ShellExecutor(
            baseDir,
            locator,
            store,
            abiProvider,
            workspaceRoot = store::filesDirFor,
            externalRoot = { roots(it)?.external },
            skillsRoot = { skillsDir },
        )
    }

    // 后台作业注册表（workenv_bg_* 三件套共用；进程内零持久化）
    val bgJobs: BackgroundJobRegistry by lazy { BackgroundJobRegistry() }

    // 工作区文件根（envs/<id>/files/）；工作区不存在 = null
    fun rootFor(envId: String): File? = store.filesDirFor(envId)

    class Roots internal constructor(
        val workspace: File,
        val external: File?,
        val externalError: String?,
        val extension: WorkEnvExtension,
        internal val paths: RootResolver,
    )

    fun roots(envId: String): Roots? {
        val extension = store.extensionFor(envId) ?: return null
        val envDir = store.envDirFor(envId) ?: return null
        val workspace = store.filesDirFor(envId) ?: return null
        val granted = extension.global && allFilesGranted()
        val external = if (granted) sharedRoot()?.takeIf { it.isDirectory && it.canRead() } else null
        val error = when {
            !extension.global -> "未开启全文件访问（工作区详情 → 配置 → 工作区拓展）"
            !granted -> "全文件访问未获 Android 授权"
            external == null -> "共享存储不可用"
            else -> null
        }
        val paths = RootResolver(workspace, external, skillsDir, RootfsDoctor.envRootTree(envDir), File(envDir, "tmp"), error)
        return Roots(workspace, external, error, extension, paths)
    }

    // 工作区整目录（envs/<id>/，含 rootfs/tmp）；不存在 = null
    fun envDirFor(envId: String): File? = store.envDirFor(envId)

    private companion object {
        const val BASE_DIR_NAME = "workenv"
    }
}
