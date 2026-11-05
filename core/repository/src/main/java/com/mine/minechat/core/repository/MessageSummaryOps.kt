package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole

// 上下文压缩摘要行的插入/展开事务体：摘要 = 链上一等节点，
// 插入 = 挂折叠点之下并把下游改挂到自己名下；展开 = 先改挂回折叠点、再删空了的摘要行
internal class MessageSummaryOps(
    private val messageDao: MessageDao,
    private val messagePartDao: MessagePartDao,
    private val tx: TransactionRunner,
) {

    suspend fun insert(
        sessionId: String,
        id: String,
        content: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String?,
    ): ChatMessage {
        val tail = messageDao.getById(foldedToId)
            ?: throw IllegalStateException("压缩失败：折叠区间末条消息不存在（$foldedToId）")
        // 门卫①：落点必须与本轮压缩是同一会话，否则静默错树，宁可当场炸
        if (tail.sessionId != sessionId) {
            throw IllegalStateException(
                "压缩失败：折叠区间末条属于会话 ${tail.sessionId}，不是传入的 $sessionId",
            )
        }
        // 门卫②：落点必须是组代表（遍历真正走到的那一行），否则摘要挂到走不到的地方 = 压缩静默失效
        val group = messageDao.getVersionsOfGroup(tail.swipeGroupId ?: tail.id)
        val rep = resolveRepresentative(group, tail)
        if (rep.id != tail.id) {
            throw IllegalStateException(
                "压缩失败：折叠区间末条不是当前选中版本（$foldedToId 所在组的代表是 ${rep.id}），摘要会挂到遍历走不到的地方",
            )
        }
        // 门卫③：必须有下游历史可保留；折叠到链尾是压缩计划的 Bug，当场炸
        if (messageDao.getChildren(tail.id).isEmpty()) {
            throw IllegalStateException("压缩失败：折叠区间末条没有下游消息（$foldedToId），无可保留的历史")
        }
        val createdAt = System.currentTimeMillis()
        val entity = MessageEntity(
            id = id,
            sessionId = sessionId,
            role = ChatRole.Assistant.name,
            // 摘要挂被折叠段末条之下：仍是单根树，flattenTimeline 不用改
            parentId = tail.id,
            swipeGroupId = id,
            versionIndex = 0,
            isSelected = true,
            content = content,
            modelId = modelId,
            createdAt = createdAt,
        )
        val part = ChatMessagePart.Summary(content, foldedFromId, foldedToId, createdAt)
        tx.run {
            // 顺序：先插摘要行、再改挂（parent_id 自引用外键要求父行先存在）；
            // 改挂排除摘要自身防自环，改挂的是 tail 原来整批孩子（下游分支逐条不变）
            messageDao.upsert(entity)
            messageDao.reparentChildren(tail.id, id, excludeId = id)
            messagePartDao.persistParts(id, listOf(part))
        }
        return entity.toDomain(listOf(part))
    }

    // 展开 = 插入的镜像：先把摘要名下的孩子改挂回折叠点，再删空了的摘要行；
    // 删前必须断言已是叶子（parent_id 级联删会带走整条下游）
    suspend fun unfold(summaryId: String) {
        val summary = messageDao.getById(summaryId)
            ?: throw IllegalStateException("展开失败：摘要行不存在（$summaryId）")
        val tailId = summary.parentId
            ?: throw IllegalStateException("展开失败：摘要行没有上游折叠点（$summaryId）")
        // 只准对摘要行调用：普通消息走这条会被静默从链上抹掉，故按分片类型拦下
        val isSummary = messagePartDao.getByMessage(summaryId).any { it.type == MessagePartType.SUMMARY }
        if (!isSummary) {
            throw IllegalStateException("展开失败：$summaryId 不是摘要行（没有 ${MessagePartType.SUMMARY} 分片）")
        }
        tx.run {
            messageDao.reparentChildren(summaryId, tailId, excludeId = summaryId)
            if (messageDao.getChildren(summaryId).isNotEmpty()) {
                throw IllegalStateException("展开失败：改挂后摘要行仍有孩子（$summaryId），拒绝删除")
            }
            messageDao.deleteById(summaryId)
        }
    }
}