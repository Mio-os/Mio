package com.mine.mio.core.domain.session

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.flow.Flow

data class RuntimeTimelineUpdate(
    val sessionId: String,
    val replyId: String? = null,
    val parts: List<ChatMessagePart> = emptyList(),
    // 仅在 SSE 断线重连且已拉齐权威快照确认空闲时为 true；普通消息失效（如用户消息刚落库）严禁误清在飞气泡。
    val reconcileIdle: Boolean = false,
    // 落库后的权威终态消息（对齐 Responses API response.completed）：客户端收到后 0ms 原位升格，免收尾 HTTP reload。
    val committedMessage: ChatMessage? = null,
    // 同槽位版本 ID 列表（重生成/新回复直接同步切版状态，零额外查库）。
    val slotVersions: List<String>? = null,
)

interface RuntimeTimelineUpdates {
    val updates: Flow<RuntimeTimelineUpdate>
}
