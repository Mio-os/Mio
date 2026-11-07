package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.model.ChatMessagePart

// 步边界插话段切换落地器（design/功能/插话轮内注入/方案.md）：循环领到插话后由端口回调，
// 落 user 行（原始 parts 保真，Document 卡不丢）→ reload 上屏 → 登记新段在飞态 → 返回新段锚。
// 消息树形状与旧「断轮重发」完全一致：U1 → A1(段1) → U2(插话) → A2(段2)，只是段 2 同 run 内继续。

// 落地一条批插话：返回新段锚（新段助手行 id，末条插话 user 行 id 供挂 parent）。
internal suspend fun landSteerSegment(
    writer: ChatTimelineWriter,
    messageRepo: MessageRepository,
    sessions: ChatSessionManager,
    sessionId: String,
    assistantId: String,
    steers: List<PendingInput>,
): Pair<String, String> {
    var parentId: String? = null
    var lastUserId = ""
    for (steer in steers) {
        val id = sessions.nextId()
        val parts = steer.parts ?: rebuildParts(steer)
        // 首条挂链尾（段 1 已由 finishSegment 落库；空段时为原链尾），后续条目依次串链
        val parent = parentId ?: messageRepo.getTimeline(sessionId).messages.lastOrNull()?.id
        messageRepo.appendUser(sessionId, id, parts, parent)
        parentId = id
        lastUserId = id
    }
    sessions.reload(sessionId)
    val newReplyId = sessions.nextId()
    writer.register(LiveGeneration(replyId = newReplyId, sessionId = sessionId, assistantId = assistantId))
    return newReplyId to lastUserId
}

// 兜底重建：原始 parts 缺失时由 PromptMessage 还原（Text+Image；Document 已在入队时拍平，无法还原）。
private fun rebuildParts(steer: PendingInput): List<ChatMessagePart> =
    steer.message.texts.map { ChatMessagePart.Text(it) } +
        steer.message.images.map { ChatMessagePart.Image(it.url) }
