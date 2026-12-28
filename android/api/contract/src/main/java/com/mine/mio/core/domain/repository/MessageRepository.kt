package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.TokenUsage

// 消息仓库：单轨 Agent 线性槽位列表（仅首条用户消息前的开场白允许切换，发消息后锁死并清废稿）。
interface MessageRepository {
    // 某会话的时间线 + 版本图，单次往返单一快照，供聊天页渲染
    suspend fun getTimeline(sessionId: String): SessionTimeline

    suspend fun getWindow(sessionId: String, request: com.mine.mio.core.model.TimelineWindowRequest): com.mine.mio.core.model.TimelineWindow

    // 可选 L2 尾页 SWR 快照读口（远端节点 0ms 秒开用，本机节点直读 Room 返回 null）。
    fun cachedTailWindow(sessionId: String): com.mine.mio.core.model.TimelineWindow? = null

    // 会话内是否已有任何消息（开场白播种前的空判定）
    suspend fun hasAnyMessage(sessionId: String): Boolean

    // 会话内是否已有任何用户消息（为 true 后禁止版本切换，仅开场白在首条用户消息前可切换）
    suspend fun hasUserMessage(sessionId: String): Boolean = false

    // 追加用户消息（新槽位）：幂等 upsert（重试复用原槽位），parts 全量落库；source 标记消息来源（UI 发送 = USER）
    suspend fun appendUser(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        source: String = MessageSource.USER,
    ): ChatMessage

    // 一批回执全部落入消息链后统一记录交付边界；跨 run 重试使用原行 ID 更新归属。
    suspend fun setReceiptPlacement(receiptIds: List<String>, placement: ReceiptPlacement?)

    // 播种开场白：仅全新会话创建时调用，texts 组成首个槽位的多版本，返回选中版本行
    suspend fun seedGreeting(
        sessionId: String,
        groupId: String,
        texts: List<String>,
        selectedIndex: Int,
        createdAt: Long,
    ): ChatMessage

    // 追加助手回复（新槽位，若已由中途检查点创建则复用原槽位）：parts 落库，usage/stats 供统计行
    suspend fun appendAssistant(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage? = null,
        lastUsage: TokenUsage? = null,
        stats: GenerationStats? = null,
        createdAt: Long = System.currentTimeMillis(),
        finishedAt: Long? = null,
    ): ChatMessage

    // 工具闭合边界增量检查点落库：幂等 upsert（标记 interrupted=true、无完成时间），不计用量、不发完成通知。
    // appendFromIndex > 0 且前缀未变时只增量插入新增分片；regenerateTargetId 非空时落入目标槽位。
    suspend fun persistAssistantCheckpoint(
        sessionId: String,
        id: String,
        parts: List<ChatMessagePart>,
        modelId: String?,
        usage: TokenUsage? = null,
        lastUsage: TokenUsage? = null,
        stats: GenerationStats? = null,
        createdAt: Long = System.currentTimeMillis(),
        appendFromIndex: Int = 0,
        regenerateTargetId: String? = null,
    ) = Unit

    // 重生成：单轨覆写目标槽位（清理同槽旧版本，不再派生多版本分支）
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

    // 插入上下文压缩摘要行：插在折叠区间末条与下一槽位之间（中点槽序）；有门卫校验，不满足即抛异常
    suspend fun insertSummary(
        sessionId: String,
        id: String,
        content: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String?,
    ): ChatMessage

    // 展开摘要：仅移除摘要行本身，恢复折叠前完整上下文
    suspend fun unfoldSummary(summaryId: String)

    suspend fun publishAutomationResult(sessionId: String, output: List<ChatMessagePart>): Boolean = false

    suspend fun deliverAutomationReceipt(sessionId: String, replyId: String?, runId: String, output: List<ChatMessagePart>): Boolean =
        if (replyId == null) publishAutomationResult(sessionId, output) else appendAutomationResult(sessionId, replyId, runId, output)

    suspend fun automationUser(sessionId: String, userId: String): ChatMessage? = null

    suspend fun automationBranch(sessionId: String, replyId: String): List<ChatMessage> = emptyList()

    suspend fun appendAutomationResult(
        sessionId: String, replyId: String, taskId: String, output: List<ChatMessagePart>,
    ): Boolean = false

    // 同槽位全部版本（左右切换时遍历）
    suspend fun versionsOf(messageId: String): List<ChatMessage>

    suspend fun sessionIdOf(messageId: String): String? = null

    suspend fun messageVersion(id: String): ChatMessage? = versionsOf(id).firstOrNull { it.id == id }

    // 左右切换：仅允许首条用户消息前的开场白切换；已有用户消息后静默忽略
    suspend fun selectVersion(messageId: String)

    // 删当前版本：同槽位仍有其他版本则自动切到相邻版本；若为最后一条则删掉本槽位，不级联下游
    suspend fun delete(messageId: String)

    // 编辑消息：原地覆写目标消息正文，不派生多版本分支
    suspend fun editMessage(messageId: String, parts: List<ChatMessagePart>): ChatMessage

    // 截断：删除槽序严格大于该消息的所有下游槽位，保留本槽位及之前；用于用户消息重试
    suspend fun resetAfter(messageId: String)

    // 截断含自身：删除槽序大于等于该消息的所有槽位（本消息及全部下游轮次）；用于助手消息重生成
    suspend fun resetFrom(messageId: String) = Unit

    // 附件引用守卫：该本地路径是否仍被任何消息分片引用（图片/文件两类）。
    // 复用附件（应用内再引用）移除待发 chip 时先查此口，有引用只摘 chip 不删文件。
    // 默认 false（无引用 = 放行删除）：测试假件与旧实现零改动；生产实现覆写真查询。
    suspend fun isAttachmentReferenced(path: String): Boolean = false
}
