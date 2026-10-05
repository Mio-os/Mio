package com.mine.minechat.core.repository

import androidx.room.withTransaction
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.dao.PartFilePathRow
import com.mine.minechat.core.database.dao.PartUsageAggRow
import com.mine.minechat.core.database.db.MineChatDatabase
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.repository.StorageStatsRepository
import com.mine.minechat.core.model.AssistantUsage
import com.mine.minechat.core.model.StorageStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 数据详情占用实现（2026-09-25 性能整改 Phase 5）。
 *
 * **改前**：一条无 WHERE 的四表联表把 `message_part` **整表每行**（含全部正文）拉回内存，再在主线程
 * 逐个 `content.toByteArray(UTF_8)`（每行一次全量字节拷贝）归纳，并对每个图片/文件在主线程做阻塞
 * `File.length()`。数据量一大就是主线程 O(全表字节量) 的分配与拷贝。
 *
 * **改后**：字节/字符/个数在 **SQL 侧 SUM**（正文不过河），图片/文件另起一条**只取 path** 的查询，
 * 归纳与 `File.length()` 一起放到 [Dispatchers.IO]。两条读同事务 = 同一快照（照 MessageRepositoryImpl
 * 的 `withTransaction` 先例），避免两查之间夹进删除导致「个数」与「大小」互相矛盾。
 * 对拍证据与口径变更见 `scratch/phase5-stats-diff.py` 与 ChangeLogs。
 */
class StorageStatsRepositoryImpl(
    private val messagePartDao: MessagePartDao,
    private val db: MineChatDatabase,
) : StorageStatsRepository {

    override suspend fun computeStats(): StorageStats {
        // 单事务两条读：聚合行 + 图片/文件路径行同一快照（事务内只留两条 DAO 调用，不长持锁）
        val (aggRows, fileRows) = db.withTransaction {
            messagePartDao.loadUsageAggRows() to messagePartDao.loadFilePathRows(fileTypes)
        }
        // 归纳 + 逐文件 File.length() 全在 IO：主线程只接最终结果
        return withContext(Dispatchers.IO) { accumulateStorageStats(aggRows, fileRows) }
    }
}

/**
 * 聚合行归纳成 [StorageStats]。
 *
 * ⚠ 顶层 `internal` 而非成员私有方法：纯函数、不碰 Room/Context ⇒ 可直接进本模块 JVM 单测
 * （照 `MessageTimeline.kt` 的先例）；最关键的一条契约（**图片/文件组的 byteTotal/charTotal
 * 是其 path 串长度，必须忽略、只取 partCount**）由 `StorageStatsAggTest` 锁死。
 *
 * ⚠ `fileRows` 的归属助手必已在 [aggRows] 里建账（同一快照、同一联表条件，且聚合查询不按 type 过滤
 * ⇒ 只在图片上出现的助手也会建账）；取不到即跳过，不抛（防御并发删除，绝不因统计页崩溃）。
 */
internal fun accumulateStorageStats(
    aggRows: List<PartUsageAggRow>,
    fileRows: List<PartFilePathRow>,
): StorageStats {
    var textBytes = 0L
    var textCharCount = 0L
    var imageCount = 0
    var documentCount = 0
    val byAssistant = LinkedHashMap<String, MutableAssistantAcc>()

    for (row in aggRows) {
        val acc = byAssistant.getOrPut(row.assistantId) {
            MutableAssistantAcc(row.assistantId, row.assistantName, row.assistantAvatar)
        }
        when (row.type) {
            // 摘要分片的内容也是**真落盘的正文**（压缩后那几轮原文换成一段摘要）⇒ 计入文本，否则统计静默少算
            MessagePartType.TEXT, MessagePartType.THINKING, MessagePartType.TOOL, MessagePartType.SUMMARY -> {
                textBytes += row.byteTotal
                textCharCount += row.charTotal
                acc.textBytes += row.byteTotal
            }
            // 图片/文件行只取个数（byteTotal/charTotal 是 path 串长度，见 MessagePartDao KDoc）
            MessagePartType.IMAGE -> imageCount += row.partCount
            MessagePartType.DOCUMENT -> documentCount += row.partCount
        }
    }

    // 文件大小必须落盘取（File.length() 无法 SQL 化）：行数远少于正文行，且只带 path 不带正文
    var imageBytes = 0L
    var documentBytes = 0L
    for (row in fileRows) {
        val bytes = fileSize(row.path)
        val acc = byAssistant[row.assistantId]
        when (row.type) {
            MessagePartType.IMAGE -> {
                imageBytes += bytes
                if (acc != null) acc.imageBytes += bytes
            }
            MessagePartType.DOCUMENT -> {
                documentBytes += bytes
                if (acc != null) acc.documentBytes += bytes
            }
        }
    }

    return StorageStats(
        textBytes = textBytes,
        imageBytes = imageBytes,
        documentBytes = documentBytes,
        textCharCount = textCharCount,
        imageCount = imageCount,
        documentCount = documentCount,
        assistantUsages = byAssistant.values.map { it.toDomain() },
    )
}

/**
 * file:// url → 磁盘文件大小；非 `file://` 协议或读失败回 0。
 *
 * ⚠ 必须经 [AttachmentPaths.localPathOf] **解码**后再取长度（2026-09-26 修复，原为裸 `removePrefix`）：
 * 落库的是 `Uri.fromFile(file).toString()`，它对空格 / `+` / 非 ASCII 做百分号转义 ⇒ 拿转义串当路径
 * 拼出的是一个**不存在**的文件，`File.length()` 静默回 0，表现为「数据详情页少算」——文件名带空格或
 * 中文的附件（国内常态）**全部计 0 字节**，且不报错、无日志、编译期无感。
 *
 * ⚠ 与差集清扫（`AttachmentRepositoryImpl`）**共用同一套解码规则是硬要求**，不是顺手复用：两处对同一行
 * 数据得出不同答案的后果不对称——这里只是少算字节，清扫那边是**把真被引用的文件判成孤儿删掉**。
 * 解码规则的唯一实现处见 [AttachmentPaths] 的 KDoc（含「为何不能用 `URLDecoder`」）。
 *
 * 非 `file://` 的 url（远端图片等）[localPathOf] 返回 null ⇒ 显式计 0：它引用不到任何本地文件。
 * 改前那条形态是 `File(远端url).length()`，同样得 0，故**总数无行为变更**，只是语义从「碰巧」变「显式」。
 */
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

/** 只取 path 的文件类分片；非空常量（Room 对空集合生成的 `IN ()` 是非法 SQL）。 */
private val fileTypes = listOf(MessagePartType.IMAGE, MessagePartType.DOCUMENT)