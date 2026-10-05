package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessageDao
import com.mine.minechat.core.database.dao.MessagePartDao
import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.SessionTimeline
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.MessageRepository

/**
 * 消息树仓库实现：把 message 表扁平行按「选中路径」重组成一条时间线（ChatGPT 式分叉树，见 [flattenTimeline]）。
 * 树约定：孩子的 parent_id 指向「具体版本行」，切版本 = 切整棵下游子树；is_selected 即落库分支指针。
 * 写操作在事务内保证「同组 is_selected 唯一」（清场再置位，见方案 §8）：重生成/左右切换。
 * 思考分片走 message_part 表（正文存 message.content），落库/读回对齐 domain [ChatMessagePart]。
 */
class MessageRepositoryImpl(
    private val messageDao: MessageDao,
    private val messagePartDao: MessagePartDao,
    private val attachments: AttachmentRepository,
    /**
     * 事务边界（生产装配点传 [RoomTransactionRunner]）。
     *
     * 本仓储原先直接收 `MineChatDatabase`，但**只拿它做一件事**：`withTransaction`。改收这个接口之后，
     * 仓储不再引用 Room 的数据库类，本模块的纯 JVM 单测也就能驱动**真实仓储逻辑**
     * ——否则「插入摘要 / 展开」这类事务体的测试只能在测试里另抄一份等价实现（自己跟自己比）。
     */
    private val tx: TransactionRunner,
) : MessageRepository {

    override suspend fun getTimeline(sessionId: String): SessionTimeline {
        // 单事务两条读：树 + 全部分片同快照（消除原先两遍独立扫描之间「夹进落库」导致的跨快照脏读）。
        // 事务内只留这两条 DAO 调用——重组/映射等纯 CPU 活全在事务外，避免延长持锁时间。
        val (rows, parts) = tx.run {
            messageDao.getBySession(sessionId) to messagePartDao.getBySession(sessionId)
        }
        if (rows.isEmpty()) return SessionTimeline(emptyList(), emptyMap())
        val partsByMessage = HashMap<String, MutableList<ChatMessagePart>>(rows.size)
        for (p in parts) p.toPart()?.let { partsByMessage.getOrPut(p.messageId) { ArrayList(2) }.add(it) }
        // distinctBy：脏数据（同组自环）下 flattenTimeline 的 visited 语义可能产出重复行，
        // 而重复 id = LazyColumn key 冲突直接崩溃；合法数据下 parent 链严格递减 ⇒ 恒等变换
        val timeline = flattenTimeline(rows).distinctBy { it.id }
        return SessionTimeline(
            messages = timeline.map { it.toDomain(partsByMessage[it.id].orEmpty()) },
            versions = buildVersions(rows),
        )
    }

    override suspend fun hasAnyMessage(sessionId: String): Boolean = messageDao.hasAnyInSession(sessionId)

    override suspend fun appendUser(sessionId: String, id: String, parts: List<ChatMessagePart>, parentId: String?): ChatMessage {
        val entity = MessageEntity(
            id = id,
            sessionId = sessionId,
            role = ChatRole.User.name,
            parentId = parentId,
            swipeGroupId = id,
            versionIndex = 0,
            isSelected = true,
            content = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content },
            modelId = null,
            createdAt = System.currentTimeMillis(),
        )
        tx.run {
            messageDao.upsert(entity)
            persistParts(id, parts)
        }
        return entity.toDomain(parts)
    }

    override suspend fun seedGreeting(
        sessionId: String,
        groupId: String,
        texts: List<String>,
        selectedIndex: Int,
        createdAt: Long,
    ): ChatMessage {
        require(texts.isNotEmpty()) { "seedGreeting：开场白文本列表为空" }
        val selected = selectedIndex.coerceIn(0, texts.lastIndex)
        val entities = texts.mapIndexed { i, text ->
            MessageEntity(
                id = if (i == 0) groupId else "${groupId}_v$i",
                sessionId = sessionId,
                role = ChatRole.Assistant.name,
                parentId = null,
                swipeGroupId = groupId,
                versionIndex = i,
                isSelected = i == selected,
                content = text,
                modelId = null,
                // +i 保证 created_at 严格递增：开场白组恒排在后续用户消息之前（时间线根检测依赖此序）
                createdAt = createdAt + i,
            )
        }
        tx.run {
            for (e in entities) {
                messageDao.upsert(e)
                persistParts(e.id, listOf(ChatMessagePart.Text(e.content)))
            }
        }
        val sel = entities[selected]
        return sel.toDomain(listOf(ChatMessagePart.Text(sel.content)))
    }

    override suspend fun appendAssistant(
        sessionId: String,
        id: String,
        parentId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        createdAt: Long,
        finishedAt: Long?,
    ): ChatMessage {
        val entity = MessageEntity(
            id = id,
            sessionId = sessionId,
            role = ChatRole.Assistant.name,
            parentId = parentId,
            swipeGroupId = id,
            versionIndex = 0,
            isSelected = true,
            content = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content },
            modelId = modelId,
            createdAt = createdAt,
            finishedAt = finishedAt,
            promptTokens = usage?.promptTokens,
            completionTokens = usage?.completionTokens,
            cachedTokens = usage?.cachedTokens,
        )
        tx.run {
            messageDao.upsert(entity)
            persistParts(id, parts)
        }
        return entity.toDomain(parts)
    }

    override suspend fun regenerate(
        existingId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage?,
        createdAt: Long,
        finishedAt: Long?,
    ): ChatMessage {
        val existing = messageDao.getById(existingId)
            ?: throw IllegalStateException("重生成失败：原消息不存在（$existingId）")
        val groupId = existing.swipeGroupId ?: existing.id
        val nextIndex = (messageDao.getVersionsOfGroup(groupId).maxOfOrNull { it.versionIndex } ?: -1) + 1
        val entity = MessageEntity(
            id = id,
            sessionId = existing.sessionId,
            role = ChatRole.Assistant.name,
            parentId = existing.parentId,
            swipeGroupId = groupId,
            versionIndex = nextIndex,
            isSelected = true,
            content = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content },
            modelId = modelId,
            createdAt = createdAt,
            finishedAt = finishedAt,
            promptTokens = usage?.promptTokens,
            completionTokens = usage?.completionTokens,
            cachedTokens = usage?.cachedTokens,
        )
        tx.run {
            messageDao.clearSelectedOfGroup(groupId)
            messageDao.upsert(entity)
            persistParts(id, parts)
        }
        return entity.toDomain(parts)
    }

    override suspend fun insertSummary(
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
            // 展开是同一套顺序的镜像（先改挂、再删行，见 [unfoldSummary]）：
            // **两次操作都以「改挂」开头**，摘要行的增删永远发生在改挂之后。
            //
            // 改挂的是 tail 原来那**整批**孩子（不是只改一条）：
            // ① 改完 tail 的唯一孩子 = 摘要 ⇒ 遍历必然经过摘要，不会溜边跳过；
            // ② 摘要在链上取的仍是「tail 原孩子里 createdAt 最早的那条」⇒ 压缩前后下游分支**逐条不变**，
            //    也不需要在 createdAt 上撒谎（fork 出的旁支同样原样保留，虽然遍历本来也只走最早一支）。
            messageDao.reparentChildren(tail.id, id)
            messageDao.upsert(entity)
            persistParts(id, listOf(part))
        }
        return entity.toDomain(listOf(part))
    }

    /**
     * [insertSummary] 的**逐条镜像**：先把摘要行名下的孩子整体改挂回折叠点，再删掉摘要行本身。
     *
     * ⚠ **删行前必须断言它已是叶子**（顺序不可换，也绝不走 [delete]）：摘要行下面挂着**整条下游**，
     * 而 `parent_id` 自引用是 `ON DELETE CASCADE` ⇒ 带着孩子删这一行 = **删掉折叠点之后的整段对话**。
     * 先改挂就没有孩子了；那三条语句合起来才是「把摘要从链上摘掉」而不伤及任何真消息的动作。
     * （与 [insertSummary] 门卫③对称：那边也不许折叠到一个没有下游的点。）
     *
     * 不扫附件：本动作只删一条摘要行（它不可能挂附件），下游是**改挂**不是删除 ⇒ 不会产生孤儿文件。
     */
    override suspend fun unfoldSummary(summaryId: String) {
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

    override suspend fun versionsOf(messageId: String): List<ChatMessage> {
        val target = messageDao.getById(messageId) ?: return emptyList()
        val groupId = target.swipeGroupId ?: target.id
        val entities = messageDao.getVersionsOfGroup(groupId)
        return buildList {
            for (e in entities) add(e.toDomain(partsOf(e.id)))
        }
    }

    override suspend fun selectVersion(messageId: String) {
        val target = messageDao.getById(messageId) ?: return
        val groupId = target.swipeGroupId ?: target.id
        tx.run {
            messageDao.clearSelectedOfGroup(groupId)
            messageDao.select(messageId)
        }
    }

    override suspend fun delete(messageId: String) {
        messageDao.deleteById(messageId)
        // 级联只删行、不删文件（性能债务 #7）：删完顺手差集清扫一次，把这一轮失去引用的附件收掉
        attachments.sweepOrphans()
    }

    override suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage {
        val existing = messageDao.getById(messageId)
            ?: throw IllegalStateException("编辑失败：消息不存在（$messageId）")
        // 编辑 = 同轮追加新版本并**开新分支**（ChatGPT 式分叉树）：原版本行及其子树原封不动（切回可见），
        // 新版本不挂任何孩子、version_index = max+1 并置为选中（下游自新版本重新生长）
        val groupId = existing.swipeGroupId ?: existing.id
        val newId = "${messageId}_edit_${System.currentTimeMillis()}"
        val entity = MessageEntity(
            id = newId,
            sessionId = existing.sessionId,
            role = existing.role,
            parentId = existing.parentId,
            swipeGroupId = groupId,
            versionIndex = (messageDao.getVersionsOfGroup(groupId).maxOfOrNull { it.versionIndex } ?: -1) + 1,
            isSelected = true,
            content = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content },
            modelId = existing.modelId,
            createdAt = System.currentTimeMillis(),
        )
        tx.run {
            messageDao.clearSelectedOfGroup(groupId)
            messageDao.upsert(entity)
            persistParts(newId, parts)
        }
        return entity.toDomain(parts)
    }

    override suspend fun resetAfter(messageId: String) {
        val target = messageDao.getById(messageId) ?: return
        // 直接子节点（该消息下方的各分支），逐个删除以触发 parent_id 自引用 ON DELETE CASCADE 递归删整棵子树
        val children = messageDao.getChildren(target.id)
        if (children.isEmpty()) return
        tx.run {
            children.forEach { messageDao.deleteById(it.id) }
        }
        // 同上：整棵子树（含各分支的图片/文件附件）只删了行，文件交给差集清扫
        attachments.sweepOrphans()
    }

    /** 某条消息的富内容分片（按 index 保序回填 Thinking/Tool/Text/Image/Document）；正文冗余存 message.content 供兜底。 */
    private suspend fun partsOf(messageId: String): List<ChatMessagePart> =
        messagePartDao.getByMessage(messageId).sortedBy { it.index }.mapNotNull { it.toPart() }

    /**
     * 单条分片行 → domain 分片（未知 type 丢弃为 null）。
     * 单条读（[partsOf]）与整会话批读（[getTimeline]）共用此处类型映射，避免两条读路径的常量漂移。
     * ⚠ `else -> null` 是「旧版 APK 回读新版数据」的唯一收容所：不认识的 type 静默丢弃（行仍在库）。
     * 新增 type 值必须同步本 when 与 [MessagePartTypeContractTest]。
     */
    private fun MessagePartEntity.toPart(): ChatMessagePart? = when (type) {
        MessagePartType.THINKING -> ChatMessagePart.Thinking(content, createdAt ?: 0L, finishedAt)
        MessagePartType.TOOL -> ChatMessagePart.Tool(name.orEmpty(), content, arguments.orEmpty())
        MessagePartType.TEXT -> ChatMessagePart.Text(content)
        MessagePartType.IMAGE -> ChatMessagePart.Image(content)
        MessagePartType.DOCUMENT -> ChatMessagePart.Document(content, name.orEmpty())
        MessagePartType.SUMMARY -> ChatMessagePart.Summary(
            content = content,
            foldedFromId = foldedFromId.orEmpty(),
            foldedToId = foldedToId.orEmpty(),
            createdAt = createdAt ?: 0L,
        )
        else -> null
    }

    /** 全量分片（Thinking/Tool/Text/Image/Document/Summary）按 index 落 message_part 表（正文冗余存 message.content 供兜底）。 */
    private suspend fun persistParts(messageId: String, parts: List<ChatMessagePart>) {
        messagePartDao.deleteByMessage(messageId)
        if (parts.isEmpty()) return
        messagePartDao.insertAll(
            parts.mapIndexed { i, p ->
                when (p) {
                    is ChatMessagePart.Thinking -> MessagePartEntity(
                        id = "${messageId}_p$i",
                        messageId = messageId,
                        type = MessagePartType.THINKING,
                        index = i,
                        content = p.content,
                        createdAt = p.createdAt.takeIf { it > 0 },
                        finishedAt = p.finishedAt,
                    )
                    is ChatMessagePart.Tool -> MessagePartEntity("${messageId}_p$i", messageId, MessagePartType.TOOL, i, p.content, p.name, arguments = p.arguments.takeIf { it.isNotBlank() })
                    is ChatMessagePart.Text -> MessagePartEntity("${messageId}_p$i", messageId, MessagePartType.TEXT, i, p.content)
                    is ChatMessagePart.Image -> MessagePartEntity("${messageId}_p$i", messageId, MessagePartType.IMAGE, i, p.url)
                    is ChatMessagePart.Document -> MessagePartEntity("${messageId}_p$i", messageId, MessagePartType.DOCUMENT, i, p.url, p.fileName)
                    is ChatMessagePart.Summary -> MessagePartEntity(
                        id = "${messageId}_p$i",
                        messageId = messageId,
                        type = MessagePartType.SUMMARY,
                        index = i,
                        content = p.content,
                        createdAt = p.createdAt.takeIf { it > 0 },
                        foldedFromId = p.foldedFromId,
                        foldedToId = p.foldedToId,
                    )
                }
            },
        )
    }
}