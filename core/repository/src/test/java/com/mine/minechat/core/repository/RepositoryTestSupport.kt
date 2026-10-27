package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.HomeUsageSnapshot
import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.dao.PartFilePathRow
import com.mine.minechat.core.database.dao.PartUsageAggRow
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.domain.repository.AttachmentRepository

/**
 * 仓储测试脚手架（[SummaryFoldRoundTripTest] 用）：内存版 DAO + 事务直通。
 *
 * 本模块的单测跑在**纯 JVM**（无 Android / 无 Room），而「插入摘要 / 展开」的价值恰恰在事务体的**语句顺序**上
 * ——要测到它就必须驱动**真实的 `MessageRepositoryImpl`**。于是两头各让一步：
 * 入口用 [TransactionRunner]（生产实现包住 `withTransaction`），存储用这里的假 DAO。
 *
 * ⚠ **假 DAO 的第一原则：宁可过度忠实地实现危险行为，也不要为了测试好过而阉割它。**
 * 具体到本文件：[FakeMessageDao.deleteById] 实现了按 `parent_id` 递归的**级联删**，
 * 它复刻的是 SQLite 在 `ON DELETE CASCADE` 下的真实行为。若把它简化成「只删这一行」，
 * 「展开摘要不会连下游一起删掉」这条断言就会**永远为真**——假绿比红更危险。
 */
internal class FakeMessageDao(initial: List<MessageEntity> = emptyList()) : MessageDao {

    val rows: MutableList<MessageEntity> = initial.toMutableList()

    /** 按 `parent_id` 自引用递归收集整棵子树（= 实体上那条 `onDelete = CASCADE` 的语义）。 */
    private fun collectSubtree(id: String, acc: MutableSet<String>) {
        if (!acc.add(id)) return
        rows.filter { it.parentId == id }.forEach { collectSubtree(it.id, acc) }
    }

    override suspend fun getBySession(sessionId: String): List<MessageEntity> =
        rows.filter { it.sessionId == sessionId }.sortedBy { it.createdAt }

    override suspend fun hasAnyInSession(sessionId: String): Boolean =
        rows.any { it.sessionId == sessionId }

    override suspend fun getById(id: String): MessageEntity? = rows.firstOrNull { it.id == id }

    override suspend fun getLastOfSession(sessionId: String): MessageEntity? =
        rows.filter { it.sessionId == sessionId }.maxByOrNull { it.createdAt }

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
        // 镜像真 SQLite 的 parent_id 外键即时校验（2026-10-27 真机 787 事故立的护栏）：
        // 改挂目标不存在 = 当场炸——旧「先改挂、后插行」顺序若回归，单测层立刻红（真机层是 787 回滚）。
        check(rows.any { it.id == newParentId }) { "FOREIGN KEY: 改挂目标不存在（$newParentId）——先插行、再改挂" }
        rows.replaceAll { if (it.parentId == oldParentId && it.id != excludeId) it.copy(parentId = newParentId) else it }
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

    override suspend fun deleteBySession(sessionId: String) {
        rows.removeAll { it.sessionId == sessionId }
    }

    override suspend fun loadHomeUsageSnapshot(since: Long, userRole: String): HomeUsageSnapshot =
        error("主页统计不属树形态测试的范围：请勿在这里调用（要测请另立用例，别让假数冒充真数）")
}

/**
 * 内存版 [MessagePartDao]：只实现压缩路径用到的四个方法。
 * [getBySession] 需要「消息 → 会话」的映射（真实现靠 JOIN `message`），故持有 [messages] 代查。
 */
internal class FakeMessagePartDao(private val messages: FakeMessageDao) : MessagePartDao {

    val parts: MutableList<MessagePartEntity> = mutableListOf()

    override suspend fun getByMessage(messageId: String): List<MessagePartEntity> =
        parts.filter { it.messageId == messageId }.sortedBy { it.index }

    override suspend fun getBySession(sessionId: String): List<MessagePartEntity> {
        val ids = messages.rows.filter { it.sessionId == sessionId }.mapTo(HashSet()) { it.id }
        return parts.filter { it.messageId in ids }.sortedBy { it.index }
    }

    override suspend fun insertAll(parts: List<MessagePartEntity>) {
        this.parts.addAll(parts)
    }

    override suspend fun deleteByMessage(messageId: String) {
        parts.removeAll { it.messageId == messageId }
    }

    override suspend fun loadUsageAggRows(): List<PartUsageAggRow> =
        error("数据详情占用不属树形态测试的范围")

    override suspend fun loadFilePathRows(types: List<String>): List<PartFilePathRow> =
        error("数据详情占用不属树形态测试的范围")

    override suspend fun loadAllAttachmentPaths(types: List<String>): List<String> =
        error("附件差集清扫不属树形态测试的范围")
}

/**
 * 附件仓库空实现：压缩的插入/展开**不碰附件**（摘要行挂不了附件，下游是改挂不是删除）。
 * 真实现要 `androidContext()`，纯 JVM 单测里本就构造不出来 —— 这也正是它必须是个接口的原因。
 */
internal class StubAttachmentRepository : AttachmentRepository {
    override suspend fun clearPending(): Int = 0
    override suspend fun sweepOrphans(keepYoungerThanMs: Long): Int = 0
}