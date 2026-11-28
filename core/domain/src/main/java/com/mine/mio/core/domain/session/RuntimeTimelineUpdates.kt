package com.mine.mio.core.domain.session

import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.flow.Flow

data class RuntimeTimelineUpdate(
    val sessionId: String,
    val replyId: String? = null,
    val parts: List<ChatMessagePart> = emptyList(),
    // 仅在 SSE 断线重连且已拉齐权威快照确认空闲时为 true；普通消息失效（如用户消息刚落库）严禁误清在飞气泡。
    val reconcileIdle: Boolean = false,
)

interface RuntimeTimelineUpdates {
    val updates: Flow<RuntimeTimelineUpdate>
}
