package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.dao.MessagePathRow
import com.mine.mio.core.database.dao.PartFilePathRow
import com.mine.mio.core.database.dao.PartSearchRow
import com.mine.mio.core.database.dao.PartUsageAggRow
import com.mine.mio.core.database.dao.SlotOrderRow
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.domain.repository.AttachmentRepository

private fun MessageEntity.pathRow() =
    MessagePathRow(id, slotId, slotOrder, versionIndex, isSelected, createdAt)

// 仓储测试脚手架：内存版 DAO + 事务直通，镜像真 SQLite 线性槽位 DAO 语义（单行删除无级联、按槽序截断）。
internal class FakeMessageDao(initial: List<MessageEntity> = emptyList()) : MessageDao {

    val rows: MutableList<MessageEntity> = initial.toMutableList()

    override suspend fun getBySession(sessionId: String): List<MessageEntity> =
        rows.filter { it.sessionId == sessionId }
            .sortedWith(compareBy<MessageEntity>({ it.slotOrder }, { it.versionIndex }, { it.createdAt }))

    override fun observeHistory(sessionId: String) = kotlinx.coroutines.flow.flowOf(
        rows.filter { it.sessionId == sessionId }
            .sortedWith(compareBy<MessageEntity>({ it.slotOrder }, { it.versionIndex }, { it.createdAt }))
            .map {
                com.mine.mio.core.database.dao.MessageHistoryRow(
                    it.id, it.role, it.createdAt, it.finishedAt, it.preview, it.statsJson,
                )
            },
    )

    override suspend fun getPath(sessionId: String) = getBySession(sessionId).map { it.pathRow() }
    override suspend fun getByIds(ids: List<String>) = rows.filter { it.id in ids }

    override suspend fun hasAnyInSession(sessionId: String): Boolean =
        rows.any { it.sessionId == sessionId }

    override suspend fun hasUserMessage(sessionId: String): Boolean =
        rows.any { it.sessionId == sessionId && it.role.equals("user", ignoreCase = true) }

    override suspend fun deleteUnselectedInSession(sessionId: String): Int {
        val before = rows.size
        rows.removeAll { it.sessionId == sessionId && !it.isSelected }
        return before - rows.size
    }

    override suspend fun deleteOtherVersionsInSlot(slotId: String, keepId: String) {
        rows.removeAll { it.slotId == slotId && it.id != keepId }
    }

    override suspend fun deleteFromSlotOrder(sessionId: String, fromOrder: Long) {
        rows.removeAll { it.sessionId == sessionId && it.slotOrder >= fromOrder }
    }

    override suspend fun getById(id: String): MessageEntity? = rows.firstOrNull { it.id == id }

    override suspend fun getSelectedOfSlot(slotId: String): MessageEntity? =
        rows.firstOrNull { it.slotId == slotId && it.isSelected }

    override suspend fun getVersionsOfSlot(slotId: String): List<MessageEntity> =
        rows.filter { it.slotId == slotId }.sortedBy { it.versionIndex }

    override suspend fun maxSlotOrder(sessionId: String): Long? =
        rows.filter { it.sessionId == sessionId }.maxOfOrNull { it.slotOrder }

    override suspend fun minSlotOrderAfter(sessionId: String, afterOrder: Long): Long? =
        rows.filter { it.sessionId == sessionId && it.slotOrder > afterOrder }.minOfOrNull { it.slotOrder }

    override suspend fun getSlotOrders(sessionId: String): List<SlotOrderRow> =
        rows.filter { it.sessionId == sessionId }
            .groupBy { it.slotId }
            .map { (slotId, items) -> SlotOrderRow(slotId, items.minOf { it.slotOrder }) }
            .sortedBy { it.slotOrder }

    override suspend fun updateSlotOrder(sessionId: String, slotId: String, newOrder: Long) {
        rows.replaceAll {
            if (it.sessionId == sessionId && it.slotId == slotId) it.copy(slotOrder = newOrder) else it
        }
    }

    override suspend fun clearSelectedOfSlot(slotId: String) {
        rows.replaceAll { if (it.slotId == slotId) it.copy(isSelected = false) else it }
    }

    override suspend fun select(id: String) {
        val i = rows.indexOfFirst { it.id == id }
        if (i >= 0) rows[i] = rows[i].copy(isSelected = true)
    }

    override suspend fun insertAll(messages: List<MessageEntity>) {
        rows += messages
    }

    override suspend fun updateReceiptPlacement(ids: List<String>, placement: String?): Int {
        val target = ids.toSet()
        var updated = 0
        rows.replaceAll {
            if (it.id in target) {
                updated++
                it.copy(receiptPlacement = placement)
            } else {
                it
            }
        }
        return updated
    }

    override suspend fun upsert(message: MessageEntity) {
        val i = rows.indexOfFirst { it.id == message.id }
        if (i >= 0) rows[i] = message else rows.add(message)
    }

    override suspend fun deleteById(id: String) {
        rows.removeAll { it.id == id }
    }

    override suspend fun deleteAfterSlotOrder(sessionId: String, afterOrder: Long) {
        rows.removeAll { it.sessionId == sessionId && it.slotOrder > afterOrder }
    }
}

// 内存版 MessagePartDao：镜像增删与增量分片计数
internal class FakeMessagePartDao(private val messages: FakeMessageDao) : MessagePartDao {

    val parts: MutableList<MessagePartEntity> = mutableListOf()
    var deleteByMessageCount: Int = 0
        private set
    var insertCalls: MutableList<List<MessagePartEntity>> = mutableListOf()
        private set

    override suspend fun getByMessage(messageId: String): List<MessagePartEntity> =
        parts.filter { it.messageId == messageId }.sortedBy { it.index }

    override suspend fun getBySession(sessionId: String): List<MessagePartEntity> {
        val ids = messages.rows.filter { it.sessionId == sessionId }.mapTo(HashSet()) { it.id }
        return parts.filter { it.messageId in ids }.sortedBy { it.index }
    }

    override suspend fun getByMessages(ids: List<String>) =
        parts.filter { it.messageId in ids }.sortedBy { it.index }

    override suspend fun getWindowSizes(ids: List<String>) =
        parts.filter { it.messageId in ids }.groupBy { it.messageId }.map { (id, items) ->
            com.mine.mio.core.database.dao.MessageWindowSize(id, items.sumOf {
                when (it.type) {
                    "text", "summary", "thinking" -> it.content.length.toLong()
                    "tool" -> (it.content.length + it.arguments.orEmpty().length).toLong()
                    else -> 0L
                }
            })
        }

    override suspend fun insertAll(parts: List<MessagePartEntity>) {
        insertCalls += parts
        for (p in parts) {
            this.parts.removeAll { it.id == p.id }
            this.parts.add(p)
        }
    }

    override suspend fun deleteByMessage(messageId: String) {
        deleteByMessageCount++
        parts.removeAll { it.messageId == messageId }
    }

    override suspend fun countContentParts(messageId: String): Int =
        parts.count { it.messageId == messageId }

    override suspend fun loadBlobSentinelContents(): List<String> {
        val liveIds = messages.rows.mapTo(HashSet()) { it.id }
        return parts.asSequence()
            .filter { it.messageId in liveIds }
            .map { it.content }
            .filter { it.startsWith(MessagePartBlobStore.SENTINEL_PREFIX) }
            .toList()
    }

    override suspend fun loadUsageAggRows(): List<PartUsageAggRow> =
        error("数据详情占用不属当前测试范围")

    override suspend fun loadFilePathRows(types: List<String>): List<PartFilePathRow> =
        error("数据详情占用不属当前测试范围")

    override suspend fun loadImageSessionReferences() = emptyList<com.mine.mio.core.database.dao.ImageSessionReferenceRow>()
    override fun observeImageReferences() = error("图库不属当前测试范围")
    override suspend fun firstImageMessageTime(reference: String): Long? =
        error("图库不属当前测试范围")

    override suspend fun loadAllAttachmentPaths(types: List<String>): List<String> =
        error("附件差集清扫不属当前测试范围")

    override suspend fun isAttachmentReferenced(types: List<String>, path: String): Boolean =
        error("附件引用守卫不属当前测试范围")

    override suspend fun searchContent(pattern: String, sessionId: String?, limit: Int): List<PartSearchRow> =
        error("会话检索不属当前测试范围")
}

// 附件仓库空实现：纯 JVM 构造不依赖 androidContext()
internal class StubAttachmentRepository : AttachmentRepository {
    override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int = 0
}
