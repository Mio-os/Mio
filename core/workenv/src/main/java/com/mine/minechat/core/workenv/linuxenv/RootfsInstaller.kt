package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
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
 * rootfs 安装链编排器（M2方案 §3.3 → M3 多实例）：**每容器独立状态机与互斥**
 * （同容器 [Mutex.tryLock] 拒双跑拿可读提示、异容器并行下载互不干扰）。
 * 流程不变：多源 failover 下载（[RootfsDownloader]，512KB 进度节拍）→ sha256 **全串硬验**
 * （不符 = 删件换下一源；**spec.sha256 空 = 跳验**，M3-D1 未校验容器）→ [TarGzExtractor]
 * 解压到 staging → [RootfsPatcher] 五修 → meta 原子写进 staging → **目录 rename 原子换位**
 * （重装 = 新树成功后删旧树，磁盘峰值 2×rootfs 知情项）→ [RootfsDoctor] 复检刷状态。
 * 卸载 = 只删该镜像目录与其 staging/old 残件（**其他容器树不动**，M3-D8）。
 * 失败/取消 = 清残件 + 状态回落落盘真相；[CancellationException] 先重抛（M1 纪律）。
 * 返回可读错误文本**不带 ❌ 前缀**（前缀归 UI/工具层拼）。
 *
 * @param specById 容器解析缝（ContainerRegistry::specById；测试注入替身）
 * @param knownIds 已知容器 id 喂给 refreshAll（ContainerRegistry::knownIds；测试注入替身）
 */
class RootfsInstaller(
    private val baseDir: File,
    private val abiProvider: () -> String,
    private val downloader: RootfsDownloader = HttpRootfsDownloader(),
    private val specById: (String) -> RootfsImageSpec?,
    private val knownIds: () -> List<String>,
    /** 后台安装作用域（[startInstall] 用）：**必须活得比页面 VM 长**——默认进程级自持。 */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val locks = ConcurrentHashMap<String, Mutex>()

    private val _status = MutableStateFlow<Map<String, LinuxEnvStatus>>(emptyMap())

    /** 全容器状态机流（imageId → 五态；containers 流 combine 消费）。 */
    val status: StateFlow<Map<String, LinuxEnvStatus>> = _status.asStateFlow()

    /** 已受理的 [startInstall] id（防同一容器并发重复受理；随执行结束移除）。 */
    private val pendingStarts = ConcurrentHashMap.newKeySet<String>()

    private val _failures = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * 最近一次**后台安装**失败的可读文本（imageId → 文本）。失败态不落盘（`check()` 只会回
     * NotInstalled/Broken），而后台安装的发起方（页面 VM）可能已经不在了，故失败必须另走出通道：
     * UI 读到即展示、随后 [clearFailure] 清除。
     */
    val failures: StateFlow<Map<String, String>> = _failures.asStateFlow()

    init {
        refreshAll()
    }

    /** 单容器状态现取（未触及过的 id = NotInstalled）。 */
    fun statusOf(imageId: String): LinuxEnvStatus = _status.value[imageId] ?: LinuxEnvStatus.NotInstalled

    /** 已知全部容器按落盘真相复检；安装任务进行中的镜像不动（防进度态被覆盖）。 */
    fun refreshAll() {
        val next = _status.value.toMutableMap()
        for (id in knownIds()) {
            if (locks[id]?.isLocked == true) continue
            next[id] = check(id)
        }
        _status.value = next
    }

    /** 单容器复检刷状态；安装任务进行中不动（防进度态被覆盖）。 */
    fun refresh(imageId: String) {
        if (locks[imageId]?.isLocked == true) return
        doRefresh(imageId)
    }

    /** 无守卫复检（锁内自用：安装/卸载收尾必须刷得动状态）。 */
    private fun doRefresh(imageId: String) {
        setStatus(imageId, check(imageId))
    }

    /** 下载安装该容器；已是 Installed 则免动作。null = 成功，非 null = 可读错误。 */
    suspend fun install(imageId: String): String? = runInstall(imageId, force = false)

    /** 重装 = 强制重下载，新树换位成功后才删旧树。 */
    suspend fun reinstall(imageId: String): String? = runInstall(imageId, force = true)

    /**
     * **后台受理安装**（添加容器一条龙专用）：立即返回，下载在 [scope] 里跑——
     * 发起方（页面 VM）随时可能被销毁，安装不得随之取消（用户点了「确定」就是意图已确认）。
     *
     * - 返 false = 拒受理（同容器已有安装任务 / 本次已在飞）；此时**不**发车；
     * - 结果只走状态流（[status] 五态）+ 失败流（[failures]），无人可等待返回值；
     * - 幂等：已 Installed 且非 force ⇒ 立即回 null 不发车（[install] 同语义）。
     */
    fun startInstall(imageId: String, force: Boolean = false): Boolean {
        if (!pendingStarts.add(imageId)) return false
        scope.launch {
            try {
                val error = runInstall(imageId, force)
                if (error != null) _failures.value = _failures.value + (imageId to error)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 兜底：runInstall 已自行收敛，此处只防执行域逃逸（不吞 CancellationException）
                _failures.value = _failures.value + (imageId to "安装失败：${e.message ?: e.javaClass.simpleName}")
            } finally {
                pendingStarts.remove(imageId)
            }
        }
        return true
    }

    /** UI 消费完某容器的后台安装失败文本后清除（防重放）。 */
    fun clearFailure(imageId: String) {
        if (imageId !in _failures.value) return
        _failures.value = _failures.value - imageId
    }

    /** 卸载 = 删该镜像目录 + 该镜像 staging/old 残件（其他容器树不动）；文件八件套零影响。 */
    suspend fun uninstall(imageId: String): String? {
        val lock = lockFor(imageId)
        if (!lock.tryLock()) return "该容器已有安装任务进行中，请稍后再卸载"
        try {
            return withContext(Dispatchers.IO) {
                val dir = RootfsDoctor.imageDir(baseDir, imageId)
                val ok = !dir.isDirectory || dir.deleteRecursively()
                RootfsDoctor.rootfsDir(baseDir).listFiles()?.forEach { f ->
                    if (f.name.startsWith("$imageId.staging-") || f.name.startsWith("$imageId.old-")) {
                        f.deleteRecursively()
                    }
                }
                doRefresh(imageId)
                if (ok) null else "卸载失败：镜像目录删不干净（${dir.path}）"
            }
        } finally {
            lock.unlock()
        }
    }

    /** 已装容器信息快照（顺带复检）；未安装/损坏 = null。 */
    suspend fun imageInfo(imageId: String): RootfsImageInfo? = withContext(Dispatchers.IO) {
        refresh(imageId)
        (statusOf(imageId) as? LinuxEnvStatus.Installed)?.image
    }

    // ---- 内部 ----

    private fun lockFor(imageId: String): Mutex = locks.computeIfAbsent(imageId) { Mutex() }

    private fun check(imageId: String): LinuxEnvStatus {
        val abi = abiProvider()
        return RootfsDoctor.check(baseDir, specById(imageId), abi)
    }

    private fun setStatus(imageId: String, next: LinuxEnvStatus) {
        _status.value = _status.value + (imageId to next)
    }

    private suspend fun runInstall(imageId: String, force: Boolean): String? {
        val lock = lockFor(imageId)
        if (!lock.tryLock()) return "该容器已有安装任务进行中，请稍候"
        try {
            return withContext(Dispatchers.IO) { doInstall(imageId, force, currentCoroutineContext().job) }
        } finally {
            lock.unlock()
        }
    }

    private fun doInstall(imageId: String, force: Boolean, job: kotlinx.coroutines.Job): String? {
        val abi = abiProvider()
        val spec = specById(imageId) ?: return "容器不存在或已删除，无法安装"
        if (!force) {
            val current = RootfsDoctor.check(baseDir, spec, abi)
            if (current is LinuxEnvStatus.Installed) {
                setStatus(imageId, current)
                return null
            }
        }
        val imageDir = RootfsDoctor.imageDir(baseDir, spec.imageId)
        val staging = File(imageDir.parentFile, "${spec.imageId}.staging-${System.nanoTime()}")
        val pkg = File(File(baseDir, "tmp").apply { mkdirs() }, "rootfs-${System.nanoTime()}.tar.gz")
        try {
            val (sourceUrl, actualSha) = downloadVerified(spec, pkg, job)
            setStatus(imageId, LinuxEnvStatus.Extracting(0))
            val rootDir = File(staging, RootfsMetaIo.ROOT_DIR_NAME).apply { mkdirs() }
            TarGzExtractor.extract(
                tarGz = pkg,
                destRoot = rootDir,
                onEntry = { setStatus(imageId, LinuxEnvStatus.Extracting(it)) },
                isActive = { job.isActive },
            )
            RootfsPatcher.patch(rootDir)
            RootfsMetaIo.writeAtomic(
                File(staging, RootfsMetaIo.META_FILE_NAME),
                RootfsMeta(
                    imageId = spec.imageId,
                    version = spec.version,
                    abi = spec.abi,
                    sha256 = actualSha, // 实算值（未校验容器也照记，NOTICE ①c M3 增补：排查用）
                    sizeBytes = pkg.length(),
                    installedAt = System.currentTimeMillis(),
                    sourceUrl = sourceUrl,
                    verified = spec.sha256.isNotBlank(), // M3-D1：空 = 跳验 = 未校验容器
                ),
            )
            swapIntoPlace(staging, imageDir)
            doRefresh(imageId)
            return null
        } catch (e: CancellationException) {
            doRefresh(imageId)
            throw e
        } catch (e: Exception) {
            doRefresh(imageId)
            return "安装失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            pkg.delete()
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    /**
     * 按 failover 序逐源下载 + sha256 分验（M3-D1）：
     * spec.sha256 空 = **跳验**（未校验容器，首个可用源即收）；非空 = 全串硬验不符删件换源。
     * 返回 (实际下载源, 实算 sha256)；全源失败抛 [IOException]（聚合末次原因）。
     */
    private fun downloadVerified(
        spec: RootfsImageSpec,
        pkg: File,
        job: kotlinx.coroutines.Job,
    ): Pair<String, String> {
        var lastError = "无可用镜像源"
        for (url in spec.urls) {
            if (!job.isActive) throw CancellationException("rootfs 安装已取消")
            setStatus(spec.imageId, LinuxEnvStatus.Downloading(0))
            try {
                val sha = downloader.download(
                    url = url,
                    dest = pkg,
                    onProgress = { bytes ->
                        // sizeBytes 未知（自定义条目）= -1 不定量（Downloading 契约，M3）
                        val pct = if (spec.sizeBytes > 0) {
                            (bytes * 100 / spec.sizeBytes).toInt().coerceIn(0, 100)
                        } else -1
                        setStatus(spec.imageId, LinuxEnvStatus.Downloading(pct))
                    },
                    isActive = { job.isActive },
                )
                if (spec.sha256.isBlank() || sha.equals(spec.sha256, ignoreCase = true)) return url to sha
                lastError = "sha256 校验不符（镜像可能被篡改或传输损坏）"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
            pkg.delete()
        }
        throw IOException("全部 ${spec.urls.size} 个镜像源均失败：$lastError")
    }

    /** staging → 正式目录换位：旧树先挪 `.old-*`，新树 rename 失败则回滚旧树，成功后删旧。 */
    private fun swapIntoPlace(staging: File, imageDir: File) {
        imageDir.parentFile?.mkdirs()
        var old: File? = null
        if (imageDir.exists()) {
            old = File(imageDir.parentFile, "${imageDir.name}.old-${System.nanoTime()}")
            if (!imageDir.renameTo(old)) throw IOException("旧镜像目录挪位失败")
        }
        try {
            Files.move(staging.toPath(), imageDir.toPath())
        } catch (e: Exception) {
            val rollback = old
            if (rollback != null && !rollback.renameTo(imageDir)) {
                throw IOException("换位失败且旧树回滚失败：${e.message ?: e.javaClass.simpleName}", e)
            }
            throw e
        }
        old?.deleteRecursively()
    }
}
