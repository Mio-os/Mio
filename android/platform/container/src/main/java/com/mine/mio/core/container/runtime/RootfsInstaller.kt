package com.mine.mio.core.container.runtime

import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.container.filecore.FileOps
import com.mine.mio.core.container.store.ContainerMetaIo
import com.mine.mio.core.container.store.ContainerStore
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
import java.util.concurrent.ConcurrentHashMap

// 容器安装链编排器：每工作环境独立状态机与互斥（同环境拒双跑、异环境并行）。
// 流程：failover 逐源下载（不校验 sha256，实算照记 meta）→ 解压 staging → 五修 →
// meta 原子写 → 目录 rename 原子换位 → Doctor 复检。落点 = containers/<id>/rootfs/，
// 删工作环境即随删（同生共死）；失败/取消清残件，返回可读错误文本（不带 ❌ 前缀）。
class RootfsInstaller(
    private val store: ContainerStore,
    private val abiProvider: () -> String,
    private val downloader: RootfsDownloader = HttpRootfsDownloader(),
    private val specFor: (String) -> RootfsImageSpec? = { RootfsRegistry.specFor(it) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val locks = ConcurrentHashMap<String, Mutex>()
    private val _status = MutableStateFlow<Map<String, ContainerRuntimeStatus>>(emptyMap())

    // 全区容器状态机流（envId → 五态）
    val status: StateFlow<Map<String, ContainerRuntimeStatus>> = _status.asStateFlow()

    // 已受理的 startInstall envId（防同环境并发重复受理；随执行结束移除）
    private val pendingStarts = ConcurrentHashMap.newKeySet<String>()

    private val _failures = MutableStateFlow<Map<String, String>>(emptyMap())

    // 最近一次后台安装失败的可读文本（失败态不落盘，UI 读到即展示，随后 clearFailure 清除）
    val failures: StateFlow<Map<String, String>> = _failures.asStateFlow()

    fun statusOf(envId: String): ContainerRuntimeStatus = _status.value[envId] ?: check(envId)

    fun refresh(envId: String) {
        if (locks[envId]?.isLocked == true) return
        doRefresh(envId)
    }

    private fun doRefresh(envId: String) {
        setStatus(envId, check(envId))
    }

    suspend fun install(envId: String, url: String = ""): String? = runInstall(envId, force = false, url = url)

    suspend fun reinstall(envId: String, url: String = ""): String? = runInstall(envId, force = true, url = url)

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

    fun clearFailure(envId: String) {
        if (envId !in _failures.value) return
        _failures.value = _failures.value - envId
    }

    suspend fun uninstall(envId: String): String? {
        val lock = lockFor(envId)
        if (!lock.tryLock()) return "该 Linux 容器正在安装，请稍后再卸载"
        try {
            return withContext(Dispatchers.IO) {
                val envDir = store.envDirFor(envId)
                    ?.takeIf { File(it, ContainerMetaIo.META_FILE_NAME).isFile }
                    ?: return@withContext "Linux 容器不存在或已删除"
                val dir = RootfsDoctor.envRootfsDir(envDir)
                if (dir.exists() || FileOps.isSymlinkOrReparsePoint(dir.toPath())) {
                    FileOps.deleteTreeNoFollow(dir)
                }
                val ok = !dir.exists() && !FileOps.isSymlinkOrReparsePoint(dir.toPath())
                RootfsDoctor.envMetaFile(envDir).delete()
                envDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith("${RootfsDoctor.ROOTFS_DIR_NAME}.staging-") ||
                        f.name.startsWith("${RootfsDoctor.ROOTFS_DIR_NAME}.old-") ||
                        f.name.startsWith("${RootfsDoctor.META_FILE_NAME}.staging-") ||
                        f.name.startsWith("${RootfsDoctor.META_FILE_NAME}.old-")
                    ) {
                        FileOps.deleteTreeNoFollow(f)
                    }
                }
                doRefresh(envId)
                if (ok) null else "卸载失败：容器目录删不干净（${dir.path}）"
            }
        } finally {
            lock.unlock()
        }
    }

    suspend fun imageInfo(envId: String): RootfsImageInfo? = withContext(Dispatchers.IO) {
        refresh(envId)
        (statusOf(envId) as? ContainerRuntimeStatus.Installed)?.image
    }

    fun rootTreePath(envId: String): String =
        store.envDirFor(envId)?.let { RootfsDoctor.envRootTree(it).absolutePath } ?: "-"

    internal fun resolveSpec(url: String): RootfsImageSpec? =
        RootfsSpecResolver.resolve(url, abiProvider(), specFor)

    fun defaultUrl(): String = specFor(abiProvider())?.urls?.firstOrNull() ?: ""

    private fun lockFor(envId: String): Mutex = locks.computeIfAbsent(envId) { Mutex() }

    private fun check(envId: String): ContainerRuntimeStatus {
        val envDir = store.envDirFor(envId) ?: return ContainerRuntimeStatus.NotInstalled
        return RootfsDoctor.check(envDir)
    }

    private fun setStatus(envId: String, next: ContainerRuntimeStatus) {
        _status.value = _status.value + (envId to next)
    }

    private suspend fun runInstall(envId: String, force: Boolean, url: String = ""): String? {
        val lock = lockFor(envId)
        if (!lock.tryLock()) return "该 Linux 容器已有安装任务进行中，请稍候"
        try {
            return withContext(Dispatchers.IO) { doInstall(envId, force, currentCoroutineContext().job, url) }
        } finally {
            lock.unlock()
        }
    }

    private fun doInstall(envId: String, force: Boolean, job: kotlinx.coroutines.Job, url: String = ""): String? {
        val envDir = store.envDirFor(envId)
            ?.takeIf { File(it, ContainerMetaIo.META_FILE_NAME).isFile }
            ?: return "Linux 容器不存在或已删除"
        val spec = resolveSpec(url) ?: return "本机 ABI（${abiProvider()}）暂无可用容器镜像"
        if (!force) {
            val current = RootfsDoctor.check(envDir)
            if (current is ContainerRuntimeStatus.Installed) {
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
            setStatus(envId, ContainerRuntimeStatus.Extracting(0))
            staging.mkdirs()
            TarGzExtractor.extract(
                tarGz = pkg,
                destRoot = staging,
                onEntry = { setStatus(envId, ContainerRuntimeStatus.Extracting(it)) },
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
            if (staging.exists() || FileOps.isSymlinkOrReparsePoint(staging.toPath())) {
                FileOps.deleteTreeNoFollow(staging)
            }
            stagingMeta.delete()
        }
    }

    private fun downloadVerified(
        envId: String,
        spec: RootfsImageSpec,
        pkg: File,
        job: kotlinx.coroutines.Job,
    ): Pair<String, String> {
        var lastError = "无可用镜像源"
        for (url in spec.urls) {
            if (!job.isActive) throw CancellationException("rootfs 安装已取消")
            setStatus(envId, ContainerRuntimeStatus.Downloading(0))
            try {
                val sha = downloader.download(
                    url = url,
                    dest = pkg,
                    onProgress = { bytes ->
                        val pct = if (spec.sizeBytes > 0) {
                            (bytes * 100 / spec.sizeBytes).toInt().coerceIn(0, 100)
                        } else -1
                        setStatus(envId, ContainerRuntimeStatus.Downloading(pct))
                    },
                    isActive = { job.isActive },
                )
                val expectedSha = spec.sha256.trim()
                if (expectedSha.isNotEmpty() && !sha.equals(expectedSha, ignoreCase = true)) {
                    throw IOException("镜像 SHA-256 校验失败（期望 $expectedSha，实际 $sha）")
                }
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

    private fun swapIntoPlace(staging: File, stagingMeta: File, rootfsDir: File) {
        RootfsSwapper.swap(staging, stagingMeta, rootfsDir)
    }
}
