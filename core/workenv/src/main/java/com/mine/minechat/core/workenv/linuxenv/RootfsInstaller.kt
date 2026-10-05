package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * rootfs 安装链编排器（M2方案 §3.3）：
 * 多源 failover 下载（[RootfsDownloader]，512KB 进度节拍）→ sha256 **全串硬验**（不符 = 删件换下一源）
 * → [TarGzExtractor] 解压到 staging → [RootfsPatcher] 五修 → meta 原子写进 staging
 * → **目录 rename 原子换位**（树 + meta 一次性提交；重装 = 新树成功后删旧树，磁盘峰值 2×rootfs 知情项）
 * → [RootfsDoctor] 复检刷状态。
 *
 * 并发口径：[Mutex.tryLock] 拒双跑（第二调用者拿可读提示，不排队等 4 分钟下载）；
 * 失败/取消 = 清 staging 与下载残件 + 状态回落到落盘真相；取消 [CancellationException] 先重抛（M1 纪律）。
 * 返回可读错误文本**不带 ❌ 前缀**（前缀归 UI/工具层拼，M1 口径）。
 */
class RootfsInstaller(
    private val baseDir: File,
    private val abiProvider: () -> String,
    private val downloader: RootfsDownloader = HttpRootfsDownloader(),
    private val specProvider: (String) -> RootfsImageSpec? = RootfsRegistry::specFor,
) {

    private val mutex = Mutex()
    private val _status = MutableStateFlow<LinuxEnvStatus>(LinuxEnvStatus.NotInstalled)

    /** 状态机流（五态，[LinuxEnvRepository.status] 直供）。 */
    val status: StateFlow<LinuxEnvStatus> = _status.asStateFlow()

    init {
        refresh()
    }

    /** 按落盘真相复检并刷新 [status]；安装任务进行中不动（防进度态被外部调用覆盖）。 */
    fun refresh(): LinuxEnvStatus {
        if (mutex.isLocked) return _status.value
        return doRefresh()
    }

    /** 无守卫复检（锁内自用：安装收尾必须刷得动状态）。 */
    private fun doRefresh(): LinuxEnvStatus {
        val abi = abiProvider()
        val next = RootfsDoctor.check(baseDir, specProvider(abi), abi)
        _status.value = next
        return next
    }

    /** 下载安装默认镜像；已是 Installed 则免动作。null = 成功，非 null = 可读错误。 */
    suspend fun install(): String? = runInstall(force = false)

    /** 重装 = 强制重下载，新树换位成功后才删旧树。 */
    suspend fun reinstall(): String? = runInstall(force = true)

    /** 卸载 = 删整个 `rootfs/` 注册区（含旧版残留树与 staging 残件）；文件八件套零影响。 */
    suspend fun uninstall(): String? {
        if (!mutex.tryLock()) return "已有安装任务进行中，请稍后再卸载"
        try {
            return withContext(Dispatchers.IO) {
                val dir = RootfsDoctor.rootfsDir(baseDir)
                val ok = !dir.isDirectory || dir.deleteRecursively()
                doRefresh()
                if (ok) null else "卸载失败：镜像目录删不干净（${dir.path}）"
            }
        } finally {
            mutex.unlock()
        }
    }

    /** 已装镜像信息快照（顺带复检）；未安装/损坏 = null。 */
    suspend fun imageInfo(): RootfsImageInfo? = withContext(Dispatchers.IO) {
        (refresh() as? LinuxEnvStatus.Installed)?.image
    }

    // ---- 内部 ----

    private suspend fun runInstall(force: Boolean): String? {
        if (!mutex.tryLock()) return "已有安装任务进行中，请稍候"
        try {
            return withContext(Dispatchers.IO) { doInstall(force, currentCoroutineContext().job) }
        } finally {
            mutex.unlock()
        }
    }

    private fun doInstall(force: Boolean, job: kotlinx.coroutines.Job): String? {
        val abi = abiProvider()
        val spec = specProvider(abi) ?: return "本机 ABI（$abi）暂无注册 rootfs 镜像，无法安装"
        if (!force) {
            val current = RootfsDoctor.check(baseDir, spec, abi)
            if (current is LinuxEnvStatus.Installed) {
                _status.value = current
                return null
            }
        }
        val imageDir = RootfsDoctor.imageDir(baseDir, spec.imageId)
        val staging = File(imageDir.parentFile, "${spec.imageId}.staging-${System.nanoTime()}")
        val pkg = File(File(baseDir, "tmp").apply { mkdirs() }, "rootfs-${System.nanoTime()}.tar.gz")
        try {
            val sourceUrl = downloadVerified(spec, pkg, job)
            _status.value = LinuxEnvStatus.Extracting(0)
            val rootDir = File(staging, RootfsMetaIo.ROOT_DIR_NAME).apply { mkdirs() }
            TarGzExtractor.extract(
                tarGz = pkg,
                destRoot = rootDir,
                onEntry = { _status.value = LinuxEnvStatus.Extracting(it) },
                isActive = { job.isActive },
            )
            RootfsPatcher.patch(rootDir)
            RootfsMetaIo.writeAtomic(
                File(staging, RootfsMetaIo.META_FILE_NAME),
                RootfsMeta(
                    imageId = spec.imageId,
                    version = spec.version,
                    abi = spec.abi,
                    sha256 = spec.sha256,
                    sizeBytes = pkg.length(),
                    installedAt = System.currentTimeMillis(),
                    sourceUrl = sourceUrl,
                ),
            )
            swapIntoPlace(staging, imageDir)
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
        }
    }

    /** 按 failover 序逐源下载 + sha256 硬验；全部失败抛 [IOException]（聚合末次原因）。 */
    private fun downloadVerified(
        spec: RootfsImageSpec,
        pkg: File,
        job: kotlinx.coroutines.Job,
    ): String {
        var lastError = "无可用镜像源"
        for (url in spec.urls) {
            if (!job.isActive) throw CancellationException("rootfs 安装已取消")
            _status.value = LinuxEnvStatus.Downloading(0)
            try {
                val sha = downloader.download(
                    url = url,
                    dest = pkg,
                    onProgress = { bytes ->
                        val pct = if (spec.sizeBytes > 0) {
                            (bytes * 100 / spec.sizeBytes).toInt().coerceIn(0, 100)
                        } else 0
                        _status.value = LinuxEnvStatus.Downloading(pct)
                    },
                    isActive = { job.isActive },
                )
                if (sha.equals(spec.sha256, ignoreCase = true)) return url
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
