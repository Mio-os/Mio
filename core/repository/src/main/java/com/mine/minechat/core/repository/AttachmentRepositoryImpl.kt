package com.mine.minechat.core.repository

import android.content.Context
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.domain.MaintenanceGate
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.MediaRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// 附件文件仓库实现：差集清扫失去引用的孤儿附件文件；文件操作全走 IO
class AttachmentRepositoryImpl(
    private val context: Context,
    private val messagePartDao: MessagePartDao,
    private val media: MediaRepository,
    private val sweepChanges: suspend () -> Unit = {},
) : AttachmentRepository {
    override suspend fun retainExistingImages() = media.retainExistingImages()

    override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int {
        // 备份/恢复维护期不删任何附件：快照可能正在复制同一批文件。
        if (MaintenanceGate.isActive()) return 0
        sweepChanges()
        retainExistingImages()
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
                    !media.ownsLocalImage(file) &&
                    file.delete()
            } ?: 0
        }
    }
}

// 只取图片/文件两类分片；必须非空（Room 对空集合生成 IN () 是非法 SQL）
private val attachmentTypes = listOf("image", "document")