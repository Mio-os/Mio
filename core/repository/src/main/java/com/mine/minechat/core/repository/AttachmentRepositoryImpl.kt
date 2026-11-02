package com.mine.minechat.core.repository

import android.content.Context
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.domain.MaintenanceGate
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.repository.AttachmentRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 附件文件仓库实现（P9-2 单段式：选择即落 upload；「差扫」是唯一的清扫半边）。
 * 语义、两条判据、年龄闸门取值的理由见 [AttachmentRepository] 的 KDoc。
 *
 * 全部文件操作走 [Dispatchers.IO]；DB 侧只有一条单表查询（引用集合），不参与事务——差集允许跨快照，
 * 差集算错的最坏后果是「这次没收掉」，下次启动还会再来一遍，不需要与删除操作原子。
 */
class AttachmentRepositoryImpl(
    private val context: Context,
    private val messagePartDao: MessagePartDao,
) : AttachmentRepository {

    override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int {
        // 备份/恢复维护期不删任何附件：快照可能正在复制同一批文件。
        if (MaintenanceGate.isActive()) return 0
        // 引用集合：只认本地文件路径（远端 url 引用不到本地文件，不能拿来「保住」同名文件）
        val referenced = HashSet<String>()
        messagePartDao.loadAllAttachmentPaths(attachmentTypes).forEach { url ->
            AttachmentPaths.localPathOf(url)?.let(referenced::add)
        }
        val dir = File(context.filesDir, AttachmentRepository.UploadDirName)
        val cutoff = System.currentTimeMillis() - keepYoungerThanMs
        return withContext(Dispatchers.IO) {
            dir.listFiles()?.count { file ->
                file.isFile &&
                    file.absolutePath !in referenced &&
                    file.lastModified() < cutoff &&
                    file.delete()
            } ?: 0
        }
    }
}

/** 只取图片/文件两类分片；非空常量（Room 对空集合生成的 `IN ()` 是非法 SQL）。 */
private val attachmentTypes = listOf("image", "document")