package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.attachment.writeImageFile
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.ReplyImageRepository
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class ReplyImageRepositoryImpl(
    private val filesDir: File,
    private val messages: MessageDao,
    private val parts: MessagePartDao,
    private val tx: TransactionRunner,
) : ReplyImageRepository {
    override suspend fun claim(sessionId: String, replyId: String): String? {
        val reply = messages.getById(replyId)?.takeIf { it.isCommittedReply(sessionId) } ?: return null
        val content = reply.content.takeIf { it.isNotBlank() } ?: return null
        if (parts.getByMessage(replyId).any { it.id == imageId(replyId) }) return null
        val claimed = withContext(Dispatchers.IO) {
            val directory = File(filesDir, "after_run_image_receipts")
            check(directory.mkdirs() || directory.isDirectory) { "无法创建自动生图记录目录" }
            val name = UUID.nameUUIDFromBytes("$sessionId/$replyId".toByteArray()).toString()
            File(directory, name).createNewFile()
        }
        return content.takeIf { claimed }
    }

    override suspend fun attach(sessionId: String, replyId: String, bytes: ByteArray): Boolean =
        withContext(Dispatchers.IO) {
            val file = writeImageFile(
                File(filesDir, AttachmentRepository.UploadDirName), bytes, AttachmentPaths.ReplyImagePrefix,
            )
            var attached = false
            try {
                tx.run {
                    if (messages.getById(replyId)?.isCommittedReply(sessionId) != true) return@run
                    val image = ChatMessagePart.Image(AttachmentPaths.FileProtocolPrefix + file.absolutePath)
                    val id = imageId(replyId)
                    val existing = parts.getByMessage(replyId)
                    if (existing.any { it.id == id }) return@run
                    val index = (existing.lastOrNull()?.index ?: -1) + 1
                    parts.insertAll(listOf(image.toPartEntity(id, replyId, index)))
                    attached = true
                }
                attached
            } finally {
                if (!attached) file.delete()
            }
        }

    private fun imageId(replyId: String) = "after_run_image:$replyId"

    private fun MessageEntity.isCommittedReply(sessionId: String): Boolean =
        this.sessionId == sessionId && role == ChatRole.Assistant.name && finishedAt != null
}
