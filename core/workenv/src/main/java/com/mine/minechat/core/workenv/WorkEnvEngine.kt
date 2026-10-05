package com.mine.minechat.core.workenv

import android.content.Context
import com.mine.minechat.core.workenv.linuxenv.LinuxEnvRepositoryImpl
import com.mine.minechat.core.workenv.linuxenv.RootfsInstaller
import com.mine.minechat.core.workenv.linuxenv.ShellExecutor
import com.mine.minechat.core.workenv.linuxenv.linuxEnvStatusSummary
import com.mine.minechat.core.workenv.probe.BinaryLocator
import com.mine.minechat.core.workenv.probe.CapabilityProbe
import com.mine.minechat.core.workenv.probe.RipgrepRunner
import com.mine.minechat.core.workenv.probe.SearchEngines
import com.mine.minechat.core.workenv.store.WorkEnvStore
import java.io.File

/**
 * WorkEnv 引擎门面（模块对 app DI 的唯一执行件，方案 §3.2）：
 * 目录树 = `filesDir/workenv/envs/<id>/{meta.json, files/}`；
 * 二进制 = `applicationInfo.nativeLibraryDir` 里的伪装 `lib*.so`（ops.md §1.5）。
 *
 * 消费面两条：AI 八件套工具（tool/ 包，直用 [store]/[search]/[rootFor] + FileOps）与
 * 用户侧 UI（WorkEnvFileRepositoryImpl）——**共用同一 PathGuard 与限额**，无第二套规则。
 */
class WorkEnvEngine(
    val baseDir: File,
    nativeLibraryDir: File,
    abiProvider: () -> String = { android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown" },
) {

    constructor(context: Context) : this(
        baseDir = File(context.filesDir, BASE_DIR_NAME),
        nativeLibraryDir = File(context.applicationInfo.nativeLibraryDir),
    )

    /** M2 rootfs 安装器：linuxEnv 门面与 probe 的 rootfsStatus 摘要**共用单例**（状态流同源）。 */
    private val rootfsInstaller by lazy { RootfsInstaller(baseDir, abiProvider) }

    val locator: BinaryLocator = BinaryLocator(nativeLibraryDir)
    val probe: CapabilityProbe = CapabilityProbe(
        locator,
        abiProvider,
        busyboxLinkDir = File(baseDir, "bin"),
        prootTmpDir = File(baseDir, "tmp"),
        rootfsStatusProvider = { linuxEnvStatusSummary(rootfsInstaller.status.value) },
    )
    val store: WorkEnvStore = WorkEnvStore(baseDir)
    val search: SearchEngines = SearchEngines(RipgrepRunner(locator.ripgrep))

    /** M2 L2 rootfs 安装链门面（LinuxEnvRepository 实现，惰性构建避免启动期触盘）。 */
    val linuxEnv: LinuxEnvRepositoryImpl by lazy { LinuxEnvRepositoryImpl(rootfsInstaller) }

    /** M2 执行链门面（shell 只走 proot 容器；前置不过抛 WorkEnvShellException 可读消息；惰性构建）。 */
    val shell: ShellExecutor by lazy {
        ShellExecutor(baseDir, locator, store, abiProvider)
    }

    /** 工作区文件根（`envs/<id>/files/`）；工作区不存在 = null（工具层据此报「已删除，请重新绑定」）。 */
    fun rootFor(envId: String): File? = store.filesDirFor(envId)

    private companion object {
        const val BASE_DIR_NAME = "workenv"
    }
}
