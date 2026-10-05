package com.mine.minechat.core.workenv

import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvFileText
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.core.workenv.filecore.FileOps
import com.mine.minechat.core.workenv.store.ZipExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [WorkEnvFileRepository] 实现（用户侧文件面）：契约是**绝不抛异常**——
 * FileOps/ZipExporter 的可读异常在这里一律收敛为 null / false（可读文本归 UI 拼），
 * 工作区不存在（含绑定列悬空）同样收敛为 null。
 */
class WorkEnvFileRepositoryImpl(private val engine: WorkEnvEngine) : WorkEnvFileRepository {

    override suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>? = io {
        engine.rootFor(envId)?.let { FileOps.list(it, relPath) }
    }

    override suspend fun readText(envId: String, relPath: String, maxBytes: Int): WorkEnvFileText? = io {
        engine.rootFor(envId)?.let { FileOps.readText(it, relPath, maxBytes) }
    }

    override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? = io {
        engine.rootFor(envId)?.let { FileOps.importBytes(it, relDir, name, bytes) }
    }

    override suspend fun delete(envId: String, relPath: String): Boolean =
        io { engine.rootFor(envId)?.let { FileOps.delete(it, relPath) > 0 } } ?: false

    override suspend fun exportZip(envId: String): ByteArray? = io {
        engine.rootFor(envId)?.let { ZipExporter.export(it) }
    }

    override suspend fun stats(envId: String): WorkEnvStats =
        io { engine.rootFor(envId)?.let { FileOps.stats(it) } } ?: WorkEnvStats(0, 0L)

    // 首调真 exec 探测（进程 spawn × 数枚，各 3s 超时上限），必须 IO 调度不上主线程
    override suspend fun capabilities(): WorkEnvCapability =
        withContext(Dispatchers.IO) { engine.probe.get() }

    /** IO 调度 + 异常收敛（[WorkEnvFileRepository] 的 null/false 契约唯一落点）。 */
    private suspend fun <T> io(block: () -> T?): T? = try {
        withContext(Dispatchers.IO) { block() }
    } catch (e: Exception) {
        null
    }
}
