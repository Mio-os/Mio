package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.dao.PartFilePathRow
import com.mine.minechat.core.database.dao.PartUsageAggRow
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.repository.GalleryImageStorage
import com.mine.minechat.core.domain.repository.StorageStatsRepository
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.model.AssistantUsage
import com.mine.minechat.core.model.StorageStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.io.File

class StorageStatsRepositoryImpl(
    private val messagePartDao: MessagePartDao,
    private val db: MineChatDatabase,
    private val media: MediaRepository,
) : StorageStatsRepository {

    override fun observeStats(): Flow<StorageStats> {
        val messageRows = db.invalidationTracker.createFlow("message_part", "message", "session", "assistant").map {
            db.withTransaction { messagePartDao.loadUsageAggRows() to messagePartDao.loadFilePathRows(fileTypes) }
        }
        return combine(messageRows, media.observeImageStorage()) { (aggRows, fileRows), images ->
            val imageSizes = fileRows.asSequence().filter { it.type == MessagePartType.IMAGE }
                .map { it.path }.distinct().associateWith { media.localCopy(it)?.length() ?: 0L }
            accumulateStorageStats(aggRows, fileRows, images, imageSizes)
        }.distinctUntilChanged().flowOn(Dispatchers.IO)
    }
}

// 图片总数和占用来自图库，消息内的图片路径只参与助手用量归因。
internal fun accumulateStorageStats(
    aggRows: List<PartUsageAggRow>,
    fileRows: List<PartFilePathRow>,
    gallery: GalleryImageStorage,
    imageSizes: Map<String, Long> = emptyMap(),
): StorageStats {
    var textBytes = 0L
    var textCharCount = 0L
    var documentCount = 0
    val byAssistant = LinkedHashMap<String, MutableAssistantAcc>()

    for (row in aggRows) {
        val acc = byAssistant.getOrPut(row.assistantId) {
            MutableAssistantAcc(row.assistantId, row.assistantName, row.assistantAvatar)
        }
        when (row.type) {
            // 摘要分片的内容也是真落盘正文，计入文本
            MessagePartType.TEXT, MessagePartType.THINKING, MessagePartType.TOOL, MessagePartType.SUMMARY -> {
                textBytes += row.byteTotal
                textCharCount += row.charTotal
                acc.textBytes += row.byteTotal
            }
            // 文档只取个数，byteTotal/charTotal 是路径字符串长度。
            MessagePartType.DOCUMENT -> documentCount += row.partCount
        }
    }

    // 文件大小必须落盘取（File.length() 无法 SQL 化），只带 path 不带正文
    var documentBytes = 0L
    for (row in fileRows) {
        val bytes = imageSizes[row.path] ?: fileSize(row.path)
        val acc = byAssistant[row.assistantId]
        when (row.type) {
            MessagePartType.IMAGE -> if (acc != null) acc.imageBytes += bytes
            MessagePartType.DOCUMENT -> {
                documentBytes += bytes
                if (acc != null) acc.documentBytes += bytes
            }
        }
    }

    return StorageStats(
        textBytes = textBytes,
        imageBytes = gallery.localBytes,
        documentBytes = documentBytes,
        textCharCount = textCharCount,
        imageCount = gallery.count,
        documentCount = documentCount,
        assistantUsages = byAssistant.values.map { it.toDomain() },
    )
}

// file:// url → 磁盘文件大小；必须经 AttachmentPaths 解码后再取长度（与差集清扫共用同一套解码规则），
// 非 file:// 协议或读失败回 0
private fun fileSize(url: String): Long {
    val path = AttachmentPaths.localPathOf(url) ?: return 0L
    return runCatching { File(path).length() }.getOrDefault(0L)
}

private class MutableAssistantAcc(
    val assistantId: String,
    val assistantName: String,
    val assistantAvatar: String,
    var textBytes: Long = 0L,
    var imageBytes: Long = 0L,
    var documentBytes: Long = 0L,
) {
    fun toDomain() = AssistantUsage(
        assistantId = assistantId,
        assistantName = assistantName,
        assistantAvatar = assistantAvatar,
        textBytes = textBytes,
        imageBytes = imageBytes,
        documentBytes = documentBytes,
    )
}

// 只取 path 的文件类分片；必须非空（Room 对空集合生成 IN () 是非法 SQL）
private val fileTypes = listOf(MessagePartType.IMAGE, MessagePartType.DOCUMENT)