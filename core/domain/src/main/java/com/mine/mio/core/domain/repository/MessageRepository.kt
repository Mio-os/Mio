package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.TokenUsage

// 消息树仓库：会话下的 ChatGPT 式分叉消息树（版本组 + 左右切换），供聊天链路读写消息。
interface MessageRepository {
    // 某会话的时间线 + 版本图，单次往返单一快照，供聊天页渲染
    suspend fun getTimeline(sessionId: String): SessionTimeline

    suspend fun getWindow(sessionId: String, request: com.mine.mio.core.model.TimelineWindowRequest): com.mine.mio.core.model.TimelineWindow

    // 会话内是否已有任何消息（开场白播种前的空判定）
    suspend fun hasAnyMessage(sessionId: String): Boolean

    // 追加用户消息（新轮）：parentId 挂前一轮选中版本行，parts 全量落库；source 标记消息来源（UI 发送 = USER）
    suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        parentId: String?,
        source: String = MessageSource.USER,
    ): ChatMessage

    // 一批回执全部落入消息链后统一记录交付边界；跨 run 重试使用原行 ID 更新归属。
    suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?)

    // 播种开场白：仅全新会话创建时调用，texts 组成根部版本组，返回选中版本行供后续消息挂靠
    suspend fun seedGreeting(
        sessionId: String,
        groupId: String,
        texts: List<String>,
        selectedIndex: Int,
        createdAt: Long,
    ): ChatMessage

    // 追加助手回复（新轮）：parts 全量落库，usage/stats 供统计行
    suspend fun appendAssistant(
        sessionId: String,
        id: String,
        parentId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage? = null,
        lastUsage: TokenUsage? = null,
        stats: GenerationStats? = null,
        createdAt: Long = System.currentTimeMillis(),
        finishedAt: Long? = null,
    ): ChatMessage

    // 长耗时工具调用中途定期落库：幂等 upsert（标记 interrupted=true、无完成时间），不计用量、不发完成通知。
    suspend fun persistAssistantCheckpoint(
        sessionId: String,
        id: String,
        parentId: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage? = null,
        lastUsage: TokenUsage? = null,
        stats: GenerationStats? = null,
        createdAt: Long = System.currentTimeMillis(),
    ) = Unit

    // 重生成：给该轮新增一个版本并置为选中
    suspend fun regenerate(
        existingId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage? = null,
        lastUsage: TokenUsage? = null,
        stats: GenerationStats? = null,
        createdAt: Long = System.currentTimeMillis(),
        finishedAt: Long? = null,
    ): ChatMessage

    // 插入上下文压缩摘要行并架链：折叠区间后续消息改挂到摘要下；有门卫校验，不满足即抛异常
    suspend fun insertSummary(
        sessionId: String,
        id: String,
        content: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String?,
    ): ChatMessage

    // 展开摘要：摘掉摘要行并恢复折叠前链形；不可用 delete 代替（会级联删掉下游整段）
    suspend fun unfoldSummary(summaryId: String)

    suspend fun publishAutomationResult(sessionId: String, output: List<ChatMessagePart>): Boolean = false

    suspend fun deliverAutomationReceipt(sessionId: String, replyId: String?, runId: String, output: List<ChatMessagePart>): Boolean =
        if (replyId == null) publishAutomationResult(sessionId, output) else appendAutomationResult(sessionId, replyId, runId, output)

    suspend fun automationUser(sessionId: String, userId: String): ChatMessage? = null

    suspend fun automationBranch(sessionId: String, replyId: String): List<ChatMessage> = emptyList()

    suspend fun appendAutomationResult(
        sessionId: String, replyId: String, taskId: String, output: List<ChatMessagePart>,
    ): Boolean = false

    // 同组全部版本（左右切换时遍历）
    suspend fun versionsOf(messageId: String): List<ChatMessage>

    suspend fun messageVersion(id: String): ChatMessage? = versionsOf(id).firstOrNull { it.id == id }

    // 左右切换：把该版本置为当前选中
    suspend fun selectVersion(messageId: String)

    // 删一条消息，级联删其子树
    suspend fun delete(messageId: String)

    // 编辑消息：parts 作为同轮新版本追加并置为选中，原版本及子树保留
    suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage

    // 截断：删除该消息下整棵子树，保留该消息本身与之前；用于用户消息重试
    suspend fun resetAfter(messageId: String)

    // 附件引用守卫：该本地路径是否仍被任何消息分片引用（图片/文件两类）。
    // 复用附件（应用内再引用）移除待发 chip 时先查此口，有引用只摘 chip 不删文件。
    // 默认 false（无引用 = 放行删除）：测试假件与旧实现零改动；生产实现覆写真查询。
    suspend fun isAttachmentReferenced(path: String): Boolean = false
}
