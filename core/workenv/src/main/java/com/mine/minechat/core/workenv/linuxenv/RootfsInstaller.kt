package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import com.mine.minechat.core.workenv.store.WorkEnvStore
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

/**
 * 容器安装链编排器（M4 · 容器归工作区，2026-10-29 用户裁定「一个工作区就是一个容器」）：
 * **每工作区独立状态机与互斥**（同区拒双跑拿可读提示、异区并行下载互不干扰）。
 *
 * 流程：failover 逐源下载（[RootfsDownloader]，512KB 进度节拍；**sha256 一律不校验**，
 * 实算值照记 meta 排查用）→ [TarGzExtractor] 解压到 staging → [RootfsPatcher] 五修 →
 * meta 原子写进 staging → **目录 rename 原子换位**（重装 = 新树成功后删旧树，磁盘峰值 2×rootfs
 * 知情项）→ [RootfsDoctor] 复检刷状态。
 *
 * **落点 = `envs/<envId>/rootfs/`**（工作区私有）：删工作区 = 递归删整个 env 目录 ⇒ 容器随删，
 * 结构性同生共死；不存在跨工作区共享与「镜像 id」维度。
 *
 * 失败/取消 = 清残件 + 状态回落落盘真相；[CancellationException] 先重抛（M1 纪律）。
 * 返回可读错误文本**不带 ❌ 前缀**（前缀归 UI/工具层拼）。
 *
 * @param specFor 镜像源解析缝（RootfsRegistry::specFor；测试注入替身）
 * @param scope 后台安装作用域（[startInstall] 用）：**必须活得比页面 VM 长**——默认进程级自持。
 */
class RootfsInstaller(
    private val store: WorkEnvStore,
    private val abiProvider: () -> String,
    private val downloader: RootfsDownloader = HttpRootfsDownloader(),
    private val specFor: (String) -> RootfsImageSpec? = { RootfsRegistry.specFor(it) },
    /** 后台安装作用域（[startInstall] 用）：**必须活得比页面 VM 长**——默认进程级自持。 */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val locks = ConcurrentHashMap<String, Mutex>()

    private val _status = MutableStateFlow<Map<String, LinuxEnvStatus>>(emptyMap())

    /** 全区容器状态机流（envId → 五态）。 */
    val status: StateFlow<Map<String, LinuxEnvStatus>> = _status.asStateFlow()

    /** 已受理的 [startInstall] envId（防同区并发重复受理；随执行结束移除）。 */
    private val pendingStarts = ConcurrentHashMap.newKeySet<String>()

    private val _failures = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * 最近一次**后台安装**失败的可读文本（envId → 文本）。失败态不落盘（`check()` 只会回
     * NotInstalled/Broken），而后台安装的发起方（页面 VM）可能已经不在了，故失败必须另走出通道：
     * UI 读到即展示、随后 [clearFailure] 清除。
     */
    val failures: StateFlow<Map<String, String>> = _failures.asStateFlow()

    /** 单区状态现取（未触及过的 envId = NotInstalled）。 */
    fun statusOf(envId: String): LinuxEnvStatus = _status.value[envId] ?: check(envId)

    /** 单区复检刷状态；安装任务进行中不动（防进度态被覆盖）。 */
    fun refresh(envId: String) {
        if (locks[envId]?.isLocked == true) return
        doRefresh(envId)
    }

    /** 无守卫复检（锁内自用：安装/卸载收尾必须刷得动状态）。 */
    private fun doRefresh(envId: String) {
        setStatus(envId, check(envId))
    }

    /** 下载安装该区容器；已是 Installed 则免动作。null = 成功，非 null = 可读错误。 */
    suspend fun install(envId: String, url: String = ""): String? = runInstall(envId, force = false, url = url)

    /** 重装 = 强制重下载，新树换位成功后才删旧树。 */
    suspend fun reinstall(envId: String, url: String = ""): String? = runInstall(envId, force = true, url = url)

    /**
     * **后台受理安装**：立即返回，下载在 [scope] 里跑——发起方（页面 VM）随时可能被销毁，
     * 安装不得随之取消。返 false = 拒受理（同区已有安装任务）。结果走 [status] / [failures] 流。
     */
    fun startInstall(envId: String, force: Boolean = false, url: String = ""): Boolean {
        if (!pendingStarts.add(envId)) return false
        scope.launch {
            try {
                val error = runInstall(envId, force, url)
                if (error != null) _failures.value = _failures.value + (envId to error)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failures.value = _failures.value + (envId to "安装失败：${e.message ?: e.javaClass.simpleName}")
            } finally {
                pendingStarts.remove(envId)
            }
        }
        return true
    }

    /** UI 消费完某区的后台安装失败文本后清除（防重放）。 */
    fun clearFailure(envId: String) {
        if (envId !in _failures.value) return
        _failures.value = _failures.value - envId
    }

    /** 卸载 = 删本区 rootfs 目录 + 残件（他区不动）；文件八件套零影响。 */
    suspend fun uninstall(envId: String): String? {
        val lock = lockFor(envId)
        if (!lock.tryLock()) return "该工作区容器正在安装，请稍后再卸载"
        try {
            return withContext(Dispatchers.IO) {
                val envDir = store.envDirFor(envId)
                    ?.takeIf { File(it, com.mine.minechat.core.workenv.store.WorkEnvMetaIo.META_FILE_NAME).isFile }
                    ?: return@withContext "工作环境不存在或已删除"
                val dir = RootfsDoctor.envRootfsDir(envDir)
                val ok = !dir.isDirectory || dir.deleteRecursively()
                RootfsDoctor.envMetaFile(envDir).delete()
                // staging/old 残件（树与 meta 各自同级）
                envDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith("${RootfsDoctor.ROOTFS_DIR_NAME}.staging-") ||
                        f.name.startsWith("${RootfsDoctor.ROOTFS_DIR_NAME}.old-") ||
                        f.name.startsWith("${RootfsDoctor.META_FILE_NAME}.staging-") ||
                        f.name.startsWith("${RootfsDoctor.META_FILE_NAME}.old-")
                    ) {
                        if (f.isDirectory) f.deleteRecursively() else f.delete()
                    }
                }
                doRefresh(envId)
                if (ok) null else "卸载失败：容器目录删不干净（${dir.path}）"
            }
        } finally {
            lock.unlock()
        }
    }

    /** 已装容器信息快照（顺带复检）；未安装/损坏 = null。 */
    suspend fun imageInfo(envId: String): RootfsImageInfo? = withContext(Dispatchers.IO) {
        refresh(envId)
        (statusOf(envId) as? LinuxEnvStatus.Installed)?.image
    }

    /** 本区容器的落盘绝对路径（从手机根目录起写）——「配置」页展示；工作区不存在 = "-"。 */
    fun rootTreePath(envId: String): String =
        store.envDirFor(envId)?.let { RootfsDoctor.envRootTree(it).absolutePath } ?: "-"

    /**
     * 解析本次安装的镜像规格（M4：容器归工作区，允许**自定义链接**）：
     * - [url] 非空 ⇒ 自定义 spec（单源直链、sha256 不校验、总量未知 ⇒ 不定量进度）；
     * - [url] 空 ⇒ 内置官方条目（`RootfsRegistry`，按本机 ABI 取；未适配 = null）。
     * 自定义条目 displayName 由链接尾段推导（去 .tar.gz/.tgz），空则「自定义容器」。
     */
    /** 解析本次安装的镜像规格（实现见 RootfsSpecResolver）。 */
    internal fun resolveSpec(url: String): RootfsImageSpec? =
        RootfsSpecResolver.resolve(url, abiProvider(), specFor)

    /** 内置官方条目一键链接（弹窗默认填充值；本机未适配 = ""）。 */
    fun defaultUrl(): String = specFor(abiProvider())?.urls?.firstOrNull() ?: ""

    // ---- 内部 ----

    private fun lockFor(envId: String): Mutex = locks.computeIfAbsent(envId) { Mutex() }

    private fun check(envId: String): LinuxEnvStatus {
        val envDir = store.envDirFor(envId) ?: return LinuxEnvStatus.NotInstalled
        return RootfsDoctor.check(envDir)
    }

    private fun setStatus(envId: String, next: LinuxEnvStatus) {
        _status.value = _status.value + (envId to next)
    }

    private suspend fun runInstall(envId: String, force: Boolean, url: String = ""): String? {
        val lock = lockFor(envId)
        if (!lock.tryLock()) return "该工作区容器已有安装任务进行中，请稍候"
        try {
            return withContext(Dispatchers.IO) { doInstall(envId, force, currentCoroutineContext().job, url) }
        } finally {
            lock.unlock()
        }
    }

    private fun doInstall(envId: String, force: Boolean, job: kotlinx.coroutines.Job, url: String = ""): String? {
        val envDir = store.envDirFor(envId)
            ?.takeIf { File(it, com.mine.minechat.core.workenv.store.WorkEnvMetaIo.META_FILE_NAME).isFile }
            ?: return "工作环境不存在或已删除"
        val spec = resolveSpec(url) ?: return "本机 ABI（${abiProvider()}）暂无可用容器镜像"
        if (!force) {
            val current = RootfsDoctor.check(envDir)
            if (current is LinuxEnvStatus.Installed) {
                setStatus(envId, current)
                return null
            }
        }
        val rootfsDir = RootfsDoctor.envRootfsDir(envDir)
        val staging = File(envDir, "${RootfsDoctor.ROOTFS_DIR_NAME}.staging-${System.nanoTime()}")
        val stagingMeta = File(envDir, "${RootfsDoctor.META_FILE_NAME}.staging-${System.nanoTime()}")
        val pkg = File(File(envDir, "tmp").apply { mkdirs() }, "rootfs-${System.nanoTime()}.tar.gz")
        try {
            val (sourceUrl, actualSha) = downloadVerified(envId, spec, pkg, job)
            setStatus(envId, LinuxEnvStatus.Extracting(0))
            // 容器根 = staging 本身（不再多包一层 root/）
            staging.mkdirs()
            TarGzExtractor.extract(
                tarGz = pkg,
                destRoot = staging,
                onEntry = { setStatus(envId, LinuxEnvStatus.Extracting(it)) },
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
                    sha256 = actualSha, // 实算值（不校验，照记排查用）
                    sizeBytes = pkg.length(),
                    installedAt = System.currentTimeMillis(),
                    sourceUrl = sourceUrl,
                    verified = false, // 2026-10-29 用户令：一律不校验 sha256
                ),
            )
            swapIntoPlace(staging, stagingMeta, rootfsDir)
            doRefresh(envId)
            return null
        } catch (e: CancellationException) {
            doRefresh(envId)
            throw e
        } catch (e: Exception) {
            doRefresh(envId)
            return "安装失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            pkg.delete()
            if (staging.exists()) staging.deleteRecursively()
            stagingMeta.delete()
        }
    }

    /** failover 逐源下载（不校验 sha256：首个可用源即收，实算值照记 meta）；返回 (源, 实算 sha)。 */
    private fun downloadVerified(
        envId: String,
        spec: RootfsImageSpec,
        pkg: File,
        job: kotlinx.coroutines.Job,
    ): Pair<String, String> {
        var lastError = "无可用镜像源"
        for (url in spec.urls) {
            if (!job.isActive) throw CancellationException("rootfs 安装已取消")
            setStatus(envId, LinuxEnvStatus.Downloading(0))
            try {
                val sha = downloader.download(
                    url = url,
                    dest = pkg,
                    onProgress = { bytes ->
                        val pct = if (spec.sizeBytes > 0) {
                            (bytes * 100 / spec.sizeBytes).toInt().coerceIn(0, 100)
                        } else -1
                        setStatus(envId, LinuxEnvStatus.Downloading(pct))
                    },
                    isActive = { job.isActive },
                )
                // 2026-10-29 用户令：不再校验 sha256——首个可用源即收；实算 sha 照记 meta 排查用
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

    /** staging → 正式目录换位（实现见 RootfsSwapper，守 300 行门）。 */
    private fun swapIntoPlace(staging: File, stagingMeta: File, rootfsDir: File) {
        RootfsSwapper.swap(staging, stagingMeta, rootfsDir)
    }
}
