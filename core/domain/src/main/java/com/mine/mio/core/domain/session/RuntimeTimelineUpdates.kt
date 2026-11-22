package com.mine.mio.core.domain.session

import com.mine.mio.core.model.ChatMessagePart
import kotlinx.coroutines.flow.Flow

data class RuntimeTimelineUpdate(
    val sessionId: String,
    val replyId: String? = null,
    val parts: List<ChatMessagePart> = emptyList(),
)

interface RuntimeTimelineUpdates {
    val updates: Flow<RuntimeTimelineUpdate>
}
