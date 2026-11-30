package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.HomeUsageSnapshot
import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.MessagePathRow
import com.mine.mio.core.database.dao.MessagePartDao
import com.mine.mio.core.database.dao.PartFilePathRow
import com.mine.mio.core.database.dao.PartSearchRow
import com.mine.mio.core.database.dao.PartUsageAggRow
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.domain.repository.AttachmentRepository

private fun MessageEntity.pathRow() =
    MessagePathRow(id, parentId, swipeGroupId, versionIndex, isSelected, createdAt)

// 仓储测试脚手架：内存版 DAO + 事务直通，让纯 JVM 单测驱动真实 MessageRepositoryImpl；
// 假 DAO 忠实复刻 SQLite 危险行为（deleteById 按 parent_id 级联删），不许为测试好过而阉割
internal class FakeMessageDao(initial: List<MessageEntity> = emptyList()) : MessageDao {

    val rows: MutableList<MessageEntity> = initial.toMutableList()

    // 按 parent_id 递归收集整棵子树（= onDelete = CASCADE 的语义）
    private fun collectSubtree(id: String, acc: MutableSet<String>) {
        if (!acc.add(id)) return
        rows.filter { it.parentId == id }.forEach { collectSubtree(it.id, acc) }
    }

    override suspend fun getBySession(sessionId: String): List<MessageEntity> =
        rows.filter { it.sessionId == sessionId }.sortedBy { it.createdAt }

    override fun observeHistory(sessionId: String) = kotlinx.coroutines.flow.flowOf(rows.filter { it.sessionId == sessionId }.map {
        com.mine.mio.core.database.dao.MessageHistoryRow(it.id, it.role, it.createdAt, it.finishedAt, it.content.take(100),
            it.promptTokens, it.completionTokens, it.statsRequestCount, it.statsModelTimeMs, it.statsToolTimeMs, it.statsTtftSumMs, it.statsTtftCount)
    })
    override suspend fun getPath(sessionId: String) = getBySession(sessionId).map { it.pathRow() }
    override suspend fun getByIds(ids: List<String>) = rows.filter { it.id in ids }

    override suspend fun hasAnyInSession(sessionId: String): Boolean =
        rows.any { it.sessionId == sessionId }

    override suspend fun getById(id: String): MessageEntity? = rows.firstOrNull { it.id == id }

    override suspend fun getSelectedOfGroup(groupId: String): MessageEntity? =
        rows.firstOrNull { (it.swipeGroupId ?: it.id) == groupId && it.isSelected }

    override suspend fun getVersionsOfGroup(groupId: String): List<MessageEntity> =
        rows.filter { (it.swipeGroupId ?: it.id) == groupId }.sortedBy { it.versionIndex }

    override suspend fun getChildren(parentId: String): List<MessageEntity> =
        rows.filter { it.parentId == parentId }.sortedBy { it.createdAt }

    override suspend fun clearSelectedOfGroup(groupId: String) {
        rows.replaceAll { if ((it.swipeGroupId ?: it.id) == groupId) it.copy(isSelected = false) else it }
    }

    override suspend fun select(id: String) {
        val i = rows.indexOfFirst { it.id == id }
        if (i >= 0) rows[i] = rows[i].copy(isSelected = true)
    }

    override suspend fun reparentChildren(oldParentId: String, newParentId: String, excludeId: String) {
        // 镜像真 SQLite 的 parent_id 外键即时校验：改挂目标不存在 = 当场炸
        check(rows.any { it.id == newParentId }) { "FOREIGN KEY: 改挂目标不存在（$newParentId）——先插行、再改挂" }
        rows.replaceAll { if (it.parentId == oldParentId && it.id != excludeId) it.copy(parentId = newParentId) else it }
    }

    override suspend fun insertAll(messages: List<MessageEntity>) {
        rows += messages
    }

    override suspend fun upsert(message: MessageEntity) {
        val i = rows.indexOfFirst { it.id == message.id }
        if (i >= 0) rows[i] = message else rows.add(message)
    }

    override suspend fun deleteById(id: String) {
        val doomed = HashSet<String>()
        collectSubtree(id, doomed)
        rows.removeAll { it.id in doomed }
    }

    override suspend fun loadHomeUsageSnapshot(since: Long, userRole: String): HomeUsageSnapshot =
        error("主页统计不属树形态测试的范围：请勿在这里调用（要测请另立用例，别让假数冒充真数）")

    override suspend fun loadUsageBackfillRows(): List<com.mine.mio.core.database.dao.MessageUsageBackfillRow> = emptyList()
}

// 内存版 MessagePartDao：只实现压缩路径用到的方法；getBySession 靠 messages 代查「消息 → 会话」映射
internal class FakeMessagePartDao(private val messages: FakeMessageDao) : MessagePartDao {

    val parts: MutableList<MessagePartEntity> = mutableListOf()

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
        this.parts.addAll(parts)
    }

    override suspend fun deleteByMessage(messageId: String) {
        parts.removeAll { it.messageId == messageId }
    }

    override suspend fun deleteReceiptPlacements(ids: List<String>) {
        parts.removeAll { it.type == MessagePartEntity.RECEIPT_PLACEMENT && it.messageId in ids }
    }

    override suspend fun loadUsageAggRows(): List<PartUsageAggRow> =
        error("数据详情占用不属树形态测试的范围")

    override suspend fun loadFilePathRows(types: List<String>): List<PartFilePathRow> =
        error("数据详情占用不属树形态测试的范围")

    override suspend fun loadImageSessionReferences() = emptyList<com.mine.mio.core.database.dao.ImageSessionReferenceRow>()
    override fun observeImageReferences() = error("图库不属树形态测试的范围")
    override suspend fun firstImageMessageTime(reference: String): Long? =
        error("图库不属树形态测试的范围")

    override suspend fun loadAllAttachmentPaths(types: List<String>): List<String> =
        error("附件差集清扫不属树形态测试的范围")

    override suspend fun isAttachmentReferenced(types: List<String>, path: String): Boolean =
        error("附件引用守卫不属树形态测试的范围")

    override suspend fun searchContent(pattern: String, sessionId: String?, limit: Int): List<PartSearchRow> =
        error("会话检索不属树形态测试的范围")
}

// 附件仓库空实现：压缩的插入/展开不碰附件（真实现要 androidContext()，纯 JVM 构造不出来）
internal class StubAttachmentRepository : AttachmentRepository {
    override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int = 0
}
