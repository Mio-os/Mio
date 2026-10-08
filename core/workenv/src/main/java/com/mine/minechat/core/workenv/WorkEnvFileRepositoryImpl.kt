package com.mine.minechat.core.workenv

import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvFileText
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.workenv.filecore.FileOps
import com.mine.minechat.core.workenv.store.ZipExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 收敛日志标签（吞异常返 null/false 的分支都留一行）
private const val TAG = "WorkEnvRepo"

/**
 * [WorkEnvFileRepository] 实现（用户侧文件面）：契约是**绝不抛异常**——
 * FileOps/ZipExporter 的可读异常在这里一律收敛为 null / false（可读文本归 UI 拼），
 * 工作区不存在（含绑定列悬空）同样收敛为 null；**取消例外**（CancellationException 先重抛，
 * 模块铁律 §9）。每处收敛落一行 [MineLog.w]（带操作名，排障不靠猜）。
 */
class WorkEnvFileRepositoryImpl(private val engine: WorkEnvEngine) : WorkEnvFileRepository {

    override suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>? = io("listDir") {
        engine.rootFor(envId)?.let { FileOps.list(it, relPath) }
    }

    override suspend fun readText(envId: String, relPath: String, maxBytes: Int): WorkEnvFileText? = io("readText") {
        engine.rootFor(envId)?.let { FileOps.readText(it, relPath, maxBytes) }
    }

    override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? =
        io("importFile") {
            engine.rootFor(envId)?.let { FileOps.importBytes(it, relDir, name, bytes) }
        }

    override suspend fun delete(envId: String, relPath: String): Boolean =
        io("delete") { engine.rootFor(envId)?.let { FileOps.delete(it, relPath) > 0 } } ?: false

    override suspend fun exportZip(envId: String): ByteArray? = io("exportZip") {
        engine.rootFor(envId)?.let { ZipExporter.export(it) }
    }

    override suspend fun stats(envId: String): WorkEnvStats =
        io("stats") { engine.rootFor(envId)?.let { FileOps.stats(it) } } ?: WorkEnvStats(0, 0L)

    // 首调真 exec 探测（进程 spawn × 数枚，各 3s 超时上限），必须 IO 调度不上主线程
    override suspend fun capabilities(): WorkEnvCapability =
        withContext(Dispatchers.IO) { engine.probe.get() }

    /**
     * IO 调度 + 异常收敛（[WorkEnvFileRepository] 的 null/false 契约唯一落点）。
     * [op] = 操作名（日志定位用）；取消先重抛（不给调用方的取消兜底吞掉），其余异常收敛 null。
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
