package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole

/**
 * 上下文压缩摘要行的**增删**事务体（[MessageRepositoryImpl.insertSummary] / [MessageRepositoryImpl.unfoldSummary]
 * 的实现）：摘要是链上一等节点（`role = Assistant`，唯一 part = [ChatMessagePart.Summary]），
 * 插入 = 挂在折叠点之下并把下游整批改挂到自己名下；展开 = 先把下游改挂回折叠点、再删空了的摘要行。
 *
 * 三道门卫（[insert]）与删前断言（[unfold]）是本方案里唯一会碰到用户数据的顺序约束，见各处 ⚠ 注释。
 */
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
        // 门卫①：落点必须与本轮压缩的是同一个会话。跨会话时不报错的话，摘要行会落进 sessionId 的树里，
        // 而它的 parent_id 指向另一个会话的行 ⇒ 在该会话的扁平行里成了「孤儿父」，可能被根检测兜底
        // 当成根 ⇒ 整条时间线从摘要起头。静默错树，宁可当场炸。
        if (tail.sessionId != sessionId) {
            throw IllegalStateException(
                "压缩失败：折叠区间末条属于会话 ${tail.sessionId}，不是传入的 $sessionId",
            )
        }
        // 门卫②：落点必须是它那一组的**代表**（= [flattenTimeline] 下一跳真正会走到的那一行）。
        // 遍历的每一跳都按「代表行自身 id」找孩子 ⇒ 挂在非代表行下的摘要行**永远走不到**：
        // 链在那里断掉，prompt 一条没变、不报错、不抛异常 —— 压缩静默失效（看着像「压了但没用」）。
        // 判据经 [resolveRepresentative] 与遍历同源，见该函数 KDoc。
        val group = messageDao.getVersionsOfGroup(tail.swipeGroupId ?: tail.id)
        val rep = resolveRepresentative(group, tail)
        if (rep.id != tail.id) {
            throw IllegalStateException(
                "压缩失败：折叠区间末条不是当前选中版本（$foldedToId 所在组的代表是 ${rep.id}），摘要会挂到遍历走不到的地方",
            )
        }
        // 门卫③：必须有「接着要保留的历史」：折叠到链尾 = 把最新几条也压掉，那是压缩计划的 Bug，宁可当场炸
        if (messageDao.getChildren(tail.id).isEmpty()) {
            throw IllegalStateException("压缩失败：折叠区间末条没有下游消息（$foldedToId），无可保留的历史")
        }
        val createdAt = System.currentTimeMillis()
        val entity = MessageEntity(
            id = id,
            sessionId = sessionId,
            role = ChatRole.Assistant.name,
            // 摘要挂在被折叠段末条之下 ⇒ 整棵树仍是单根（老开场白 parentId==null 那条），
            // flattenTimeline 的根检测与遍历**一行都不用改**：摘要就是链上一个普通节点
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
            // ⚠ 顺序不可换：**先改挂、再插摘要行**。
            // `reparentChildren(tail, S)` 的谓词是 `WHERE parent_id = tail.id` —— 若摘要行已经插进去了，
            // 它自己就满足这个谓词（它的 parent_id 正是 tail.id），会被一并改成 `parent_id = 自己`。
            // 成自环之后遍历在折叠点断掉（下游整段从时间线上消失），而且不报错 —— 正是「静默失效」。
            // 先改挂时 S 还不存在，被挪走的就只有 tail 原来那批孩子，插进来的 S 稳稳挂在 tail 之下。
            // 展开是同一套顺序的镜像（先改挂、再删行，见 [unfold]）：
            // **两次操作都以「改挂」开头**，摘要行的增删永远发生在改挂之后。
            //
            // 改挂的是 tail 原来那**整批**孩子（不是只改一条）：
            // ① 改完 tail 的唯一孩子 = 摘要 ⇒ 遍历必然经过摘要，不会溜边跳过；
            // ② 摘要在链上取的仍是「tail 原孩子里 createdAt 最早的那条」⇒ 压缩前后下游分支**逐条不变**，
            //    也不需要在 createdAt 上撒谎（fork 出的旁支同样原样保留，虽然遍历本来也只走最早一支）。
            messageDao.reparentChildren(tail.id, id)
            messageDao.upsert(entity)
            messagePartDao.persistParts(id, listOf(part))
        }
        return entity.toDomain(listOf(part))
    }

    /**
     * [insert] 的**逐条镜像**：先把摘要行名下的孩子整体改挂回折叠点，再删掉摘要行本身。
     *
     * ⚠ **删行前必须断言它已是叶子**（顺序不可换，也绝不走 `delete`）：摘要行下面挂着**整条下游**，
     * 而 `parent_id` 自引用是 `ON DELETE CASCADE` ⇒ 带着孩子删这一行 = **删掉折叠点之后的整段对话**。
     * 先改挂就没有孩子了；那三条语句合起来才是「把摘要从链上摘掉」而不伤及任何真消息的动作。
     * （与 [insert] 门卫③对称：那边也不许折叠到一个没有下游的点。）
     *
     * 不扫附件：本动作只删一条摘要行（它不可能挂附件），下游是**改挂**不是删除 ⇒ 不会产生孤儿文件。
     */
    suspend fun unfold(summaryId: String) {
        val summary = messageDao.getById(summaryId)
            ?: throw IllegalStateException("展开失败：摘要行不存在（$summaryId）")
        val tailId = summary.parentId
            ?: throw IllegalStateException("展开失败：摘要行没有上游折叠点（$summaryId）")
        // 只准对摘要行调用：本动作 = 「把节点从链上摘掉、下游接到它父节点上」。普通消息走这条，
        // 效果是把它从链上**静默抹掉**（看着像没事，其实已经是另一棵树了），故按分片类型拦下。
        val isSummary = messagePartDao.getByMessage(summaryId).any { it.type == MessagePartType.SUMMARY }
        if (!isSummary) {
            throw IllegalStateException("展开失败：$summaryId 不是摘要行（没有 ${MessagePartType.SUMMARY} 分片）")
        }
        tx.run {
            messageDao.reparentChildren(summaryId, tailId)
            if (messageDao.getChildren(summaryId).isNotEmpty()) {
                throw IllegalStateException("展开失败：改挂后摘要行仍有孩子（$summaryId），拒绝删除")
            }
            messageDao.deleteById(summaryId)
        }
    }
}