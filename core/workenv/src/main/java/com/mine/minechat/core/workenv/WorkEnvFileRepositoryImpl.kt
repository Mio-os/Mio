package com.mine.minechat.core.workenv

import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvFileText
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.workenv.filecore.ContainerRootView
import com.mine.minechat.core.workenv.filecore.FileOps
import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import com.mine.minechat.core.workenv.store.ZipExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// 收敛日志标签（吞异常返 null/false 的分支都留一行）
private const val TAG = "WorkEnvRepo"

/**
 * [WorkEnvFileRepository] 实现（**用户侧**文件面，M4 容器根视野）。
 *
 * 视野 = 容器内 `/`：`""` 是 rootfs 根，`workspace/...` 是真实数据（转发到 `files/`），
 * `tmp/...` 转发到工作区 `tmp/`。**不给对人防范**——系统目录同样可写可删。
 *
 * 契约**绝不抛异常**：FileOps/ZipExporter 的可读异常在此一律收敛为 null / false
 * （可读文本归 UI 拼）；工作区不存在同样收敛；**取消例外**（CancellationException 先重抛）。
 */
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

    override suspend fun delete(envId: String, relPath: String): Boolean =
        io("delete") {
            val view = viewFor(envId) ?: return@io false
            view.delete(relPath) > 0
        } ?: false

    override suspend fun exportZip(envId: String): ByteArray? = io("exportZip") {
        // 导出只打真实数据区（files/）——容器系统文件不是用户资产，且会让 zip 爆掉 20MB 上限
        engine.rootFor(envId)?.let { ZipExporter.export(it) }
    }

    override suspend fun stats(envId: String): WorkEnvStats =
        io("stats") { engine.rootFor(envId)?.let { FileOps.stats(it) } } ?: WorkEnvStats(0, 0L)

    // 首调真 exec 探测（进程 spawn × 数枚，各 3s 超时上限），必须 IO 调度不上主线程
    override suspend fun capabilities(): WorkEnvCapability =
        withContext(Dispatchers.IO) { engine.probe.get() }

    /** 本区的容器根视图（工作区目录不存在 = null）；M7 外部根挂到虚拟 `ext`。 */
    private fun viewFor(envId: String): ContainerRootView? {
        val envDir = engine.envDirFor(envId) ?: return null
        return ContainerRootView(envDir, externalDir = engine.roots(envId)?.external)
    }

    /**
     * IO 调度 + 异常收敛（[WorkEnvFileRepository] 的 null/false 契约唯一落点）。
     * [op] = 操作名（日志定位用）；取消先重抛，其余异常收敛 null。
     */
    private suspend fun <T> io(op: String, block: () -> T?): T? = try {
        withContext(Dispatchers.IO) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w(TAG, "工作环境文件操作失败：op=$op", e)
        null
    }
}
