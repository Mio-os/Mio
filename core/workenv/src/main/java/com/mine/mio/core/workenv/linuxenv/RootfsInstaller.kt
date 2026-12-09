package com.mine.mio.core.workenv.linuxenv

import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.workenv.store.WorkEnvStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

// 全局共享容器安装链编排器：单节点唯一容器（workenv/container/rootfs/），跨所有工作区与日常模式复用。
// 流程：failover 逐源下载（不校验 sha256，实算照记 meta）→ 解压 staging → 五修 →
// meta 原子写 → 目录 rename 原子换位 → Doctor 复检。失败/取消清残件，返回可读错误文本（不带 ❌ 前缀）。
class RootfsInstaller(
    private val store: WorkEnvStore,
    private val abiProvider: () -> String,
    private val downloader: RootfsDownloader = HttpRootfsDownloader(),
    private val specFor: (String) -> RootfsImageSpec? = { RootfsRegistry.specFor(it) },
    // 后台安装作用域（startInstall 用）：必须活得比页面 VM 长，默认进程级自持
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val globalLock = Mutex()
    private val globalKey = LinuxEnvRepository.GLOBAL_CONTAINER_ID

    private val _status = MutableStateFlow<Map<String, LinuxEnvStatus>>(emptyMap())

    // 全局容器状态机流（GLOBAL_CONTAINER_ID → 五态）
    val status: StateFlow<Map<String, LinuxEnvStatus>> = _status.asStateFlow()

    // 已受理的 startInstall 标记（防并发重复受理；随执行结束移除）
    private val pendingStarts = ConcurrentHashMap.newKeySet<String>()

    private val _failures = MutableStateFlow<Map<String, String>>(emptyMap())

    // 最近一次后台安装失败的可读文本（失败态不落盘，UI 读到即展示，随后 clearFailure 清除）
    val failures: StateFlow<Map<String, String>> = _failures.asStateFlow()

    // 状态现取（任意 envId 均映射到全局共享容器）
    fun statusOf(envId: String = globalKey): LinuxEnvStatus = _status.value[globalKey] ?: check()

    // 复检刷状态；安装进行中不动（防进度态被覆盖）
    fun refresh(envId: String = globalKey) {
        if (globalLock.isLocked) return
        doRefresh()
    }

    // 无守卫复检（锁内自用：安装/卸载收尾必须刷得动状态）
    private fun doRefresh() {
        setStatus(check())
    }

    // 下载安装全局共享容器；已是 Installed 免动作。null = 成功，非 null = 可读错误
    suspend fun install(envId: String = globalKey, url: String = ""): String? = runInstall(force = false, url = url)

    // 重装 = 强制重下载，新树换位成功后才删旧树
    suspend fun reinstall(envId: String = globalKey, url: String = ""): String? = runInstall(force = true, url = url)

    // 后台受理安装：立即返回，下载在 scope 里跑（不随发起方销毁取消）；
    // 返 false = 拒受理（已有任务）。结果走 status / failures 流
    fun startInstall(envId: String = globalKey, force: Boolean = false, url: String = ""): Boolean {
        if (!pendingStarts.add(globalKey)) return false
        scope.launch {
            try {
                val error = runInstall(force, url)
                if (error != null) _failures.value = _failures.value + (globalKey to error)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failures.value = _failures.value + (globalKey to "安装失败：${e.message ?: e.javaClass.simpleName}")
            } finally {
                pendingStarts.remove(globalKey)
            }
        }
        return true
    }

    // UI 消费完后台安装失败文本后清除（防重放）
    fun clearFailure(envId: String = globalKey) {
        if (_failures.value.isEmpty()) return
        _failures.value = emptyMap()
    }

    // 卸载 = 删全局共享容器 rootfs 目录 + 残件（不影响任何工作区文件）
    suspend fun uninstall(envId: String = globalKey): String? {
        if (!globalLock.tryLock()) return "容器正在安装，请稍后再卸载"
        try {
            return withContext(Dispatchers.IO) {
                val containerDir = store.containerDir()
                val dir = RootfsDoctor.envRootfsDir(containerDir)
                val ok = !dir.isDirectory || dir.deleteRecursively()
                RootfsDoctor.envMetaFile(containerDir).delete()
                containerDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith("${RootfsDoctor.ROOTFS_DIR_NAME}.staging-") ||
                        f.name.startsWith("${RootfsDoctor.ROOTFS_DIR_NAME}.old-") ||
                        f.name.startsWith("${RootfsDoctor.META_FILE_NAME}.staging-") ||
                        f.name.startsWith("${RootfsDoctor.META_FILE_NAME}.old-")
                    ) {
                        if (f.isDirectory) f.deleteRecursively() else f.delete()
                    }
                }
                doRefresh()
                if (ok) null else "卸载失败：容器目录删不干净（${dir.path}）"
            }
        } finally {
            globalLock.unlock()
        }
    }

    // 已装容器信息快照（顺带复检）；未安装/损坏 = null
    suspend fun imageInfo(envId: String = globalKey): RootfsImageInfo? = withContext(Dispatchers.IO) {
        refresh()
        (statusOf() as? LinuxEnvStatus.Installed)?.image
    }

    // 全局容器落盘绝对路径
    fun rootTreePath(envId: String = globalKey): String =
        RootfsDoctor.envRootTree(store.containerDir()).absolutePath

    // 解析本次安装的镜像规格（实现见 RootfsSpecResolver；url 非空 = 自定义直链，空 = 内置条目）
    internal fun resolveSpec(url: String): RootfsImageSpec? =
        RootfsSpecResolver.resolve(url, abiProvider(), specFor)

    // 内置官方条目一键链接（弹窗默认填充值；本机未适配 = ""）
    fun defaultUrl(): String = specFor(abiProvider())?.urls?.firstOrNull() ?: ""

    // ---- 内部 ----

    private fun check(): LinuxEnvStatus = RootfsDoctor.check(store.containerDir())

    private fun setStatus(next: LinuxEnvStatus) {
        _status.value = mapOf(globalKey to next)
    }

    private suspend fun runInstall(force: Boolean, url: String = ""): String? {
        if (!globalLock.tryLock()) return "容器已有安装任务进行中，请稍候"
        try {
            return withContext(Dispatchers.IO) { doInstall(force, currentCoroutineContext().job, url) }
        } finally {
            globalLock.unlock()
        }
    }

    private fun doInstall(force: Boolean, job: kotlinx.coroutines.Job, url: String = ""): String? {
        val containerDir = store.containerDir().apply { mkdirs() }
        val spec = resolveSpec(url) ?: return "本机 ABI（${abiProvider()}）暂无可用容器镜像"
        if (!force) {
            val current = RootfsDoctor.check(containerDir)
            if (current is LinuxEnvStatus.Installed) {
                setStatus(current)
                return null
            }
        }
        val rootfsDir = RootfsDoctor.envRootfsDir(containerDir)
        val staging = File(containerDir, "${RootfsDoctor.ROOTFS_DIR_NAME}.staging-${System.nanoTime()}")
        val stagingMeta = File(containerDir, "${RootfsDoctor.META_FILE_NAME}.staging-${System.nanoTime()}")
        val pkg = File(File(containerDir, "tmp").apply { mkdirs() }, "rootfs-${System.nanoTime()}.tar.gz")
        try {
            val (sourceUrl, actualSha) = downloadVerified(spec, pkg, job)
            setStatus(LinuxEnvStatus.Extracting(0))
            staging.mkdirs()
            TarGzExtractor.extract(
                tarGz = pkg,
                destRoot = staging,
                onEntry = { setStatus(LinuxEnvStatus.Extracting(it)) },
                isActive = { job.isActive },
            )
            RootfsPatcher.patch(staging)
            RootfsMetaIo.writeAtomic(
                stagingMeta,
                RootfsMeta(
                    imageId = spec.imageId,
                    displayName = spec.displayName,
                    version = spec.version,
                    abi = spec.abi,
                    sha256 = actualSha,
                    sizeBytes = pkg.length(),
                    installedAt = System.currentTimeMillis(),
                    sourceUrl = sourceUrl,
                ),
            )
            swapIntoPlace(staging, stagingMeta, rootfsDir)
            doRefresh()
            return null
        } catch (e: CancellationException) {
            doRefresh()
            throw e
        } catch (e: Exception) {
            doRefresh()
            return "安装失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            pkg.delete()
            if (staging.exists()) staging.deleteRecursively()
            stagingMeta.delete()
        }
    }

    // failover 逐源下载（不校验 sha256：首个可用源即收，实算值照记 meta）；返回 (源, 实算 sha)
    private fun downloadVerified(
        spec: RootfsImageSpec,
        pkg: File,
        job: kotlinx.coroutines.Job,
    ): Pair<String, String> {
        var lastError = "无可用镜像源"
        for (url in spec.urls) {
            if (!job.isActive) throw CancellationException("rootfs 安装已取消")
            setStatus(LinuxEnvStatus.Downloading(0))
            try {
                val sha = downloader.download(
                    url = url,
                    dest = pkg,
                    onProgress = { bytes ->
                        val pct = if (spec.sizeBytes > 0) {
                            (bytes * 100 / spec.sizeBytes).toInt().coerceIn(0, 100)
                        } else -1
                        setStatus(LinuxEnvStatus.Downloading(pct))
                    },
                    isActive = { job.isActive },
                )
                return url to sha
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
            pkg.delete()
        }
        throw IOException("全部 ${spec.urls.size} 个镜像源均失败：$lastError")
    }

    // staging → 正式目录换位（实现见 RootfsSwapper）
    private fun swapIntoPlace(staging: File, stagingMeta: File, rootfsDir: File) {
        RootfsSwapper.swap(staging, stagingMeta, rootfsDir)
    }
}
