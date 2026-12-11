package com.mine.mio.core.workenv

import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvFileText
import com.mine.mio.core.model.WorkEnvStats
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.text.TextEncoding
import com.mine.mio.core.model.text.WindowedTextSource
import com.mine.mio.core.workenv.env.EnvironmentRootView
import com.mine.mio.core.workenv.env.HostDirectoryRootView
import com.mine.mio.core.workenv.filecore.FileOps
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import com.mine.mio.core.workenv.linuxenv.RootfsDoctor
import com.mine.mio.core.workenv.store.ZipExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// 收敛日志标签（吞异常返 null/false 的分支都留一行）
private const val TAG = "WorkEnvRepo"

// WorkEnvFileRepository 实现（用户侧文件面，容器根视野）：视野 = 容器内 `/`，系统目录同样可写可删。
// 契约绝不抛异常：可读异常一律收敛 null/false；取消例外先重抛。
class WorkEnvFileRepositoryImpl(private val engine: WorkEnvEngine) : WorkEnvFileRepository {

    override suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>? = io("listDir") {
        viewFor(envId)?.list(relPath, WorkEnvLimits.LIST_MAX_ENTRIES)
    }

    override suspend fun readText(envId: String, relPath: String, maxBytes: Int): WorkEnvFileText? = io("readText") {
        viewFor(envId)?.readText(relPath, maxBytes)
    }

    override suspend fun exportTo(envId: String, relPath: String, dest: java.io.File): Boolean =
        io("exportTo") { viewFor(envId)?.exportTo(relPath, dest) } ?: false

    override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? =
        io("importFile") {
            viewFor(envId)?.importBytes(relDir, name, bytes)
        }

    override suspend fun createEntry(envId: String, relDir: String, name: String, isDirectory: Boolean): Boolean =
        io("createEntry") { viewFor(envId)?.createEntry(relDir, name, isDirectory) } != null

    override suspend fun delete(envId: String, relPath: String): Boolean =
        io("delete") {
            val view = viewFor(envId) ?: return@io false
            view.delete(relPath) > 0
        } ?: false

    // 编辑器保存通道：复用容器视图的原子写（临时文件 + replace），按读入时检测到的编码写回
    override suspend fun writeText(
        envId: String,
        relPath: String,
        content: String,
        encodingName: String,
    ): Boolean = io("writeText") {
        viewFor(envId)?.writeText(relPath, content, TextEncoding.fromName(encodingName))
    } != null

    // M1.5 窗口化只读源：建源要流式扫全文建稀疏索引，必须 IO 调度
    override suspend fun openWindowed(envId: String, relPath: String): WindowedTextSource? =
        io("openWindowed") { viewFor(envId)?.openWindowed(relPath) }

    override suspend fun exportZip(envId: String): ByteArray? = io("exportZip") {
        containerRootDir(envId)?.let { ZipExporter.export(it) }
    }

    override suspend fun stats(envId: String): WorkEnvStats =
        io("stats") { containerRootDir(envId)?.let { FileOps.stats(it) } } ?: WorkEnvStats(0, 0L)

    // 首调真 exec 探测，必须 IO 调度不上主线程
    override suspend fun capabilities(): WorkEnvCapability =
        withContext(Dispatchers.IO) { engine.probe.get() }

    // 工作环境文件视图：
    // - Android PRoot 容器环境仅展示该容器自身的 rootfs 树（envs/<envId>/rootfs/）；
    // - Windows / Linux 宿主机（即使启用了 WindowsSandbox / bubblewrap 沙箱）直接以宿主机工作目录为根。
    private fun viewFor(envId: String): EnvironmentRootView? =
        containerRootDir(envId)?.let(::HostDirectoryRootView)

    private fun containerRootDir(envId: String): File? {
        val isAndroidProot = engine.platformProfile.osName.equals("Android", ignoreCase = true) &&
            engine.platformProfile.supportsContainer
        if (isAndroidProot) {
            val envDir = engine.envDirFor(envId) ?: return null
            if (RootfsDoctor.check(envDir) !is LinuxEnvStatus.Installed) return null
            return RootfsDoctor.envRootTree(envDir).takeIf { it.isDirectory }
        }
        return engine.roots(envId)?.workspace
    }

    // IO 调度 + 异常收敛（null/false 契约唯一落点）：取消先重抛，其余异常收敛 null
    private suspend fun <T> io(op: String, block: () -> T?): T? = try {
        withContext(Dispatchers.IO) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w(TAG, "工作环境文件操作失败：op=$op", e)
        null
    }
}
