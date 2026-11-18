package com.mine.minechat.core.runtime

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.domain.session.RuntimeTimelineUpdate
import com.mine.minechat.core.domain.session.RuntimeTimelineUpdates
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class RuntimeTimeline : RuntimeTimelineUpdates {
    private val stream = MutableSharedFlow<RuntimeTimelineUpdate>(extraBufferCapacity = 64)
    override val updates = stream.asSharedFlow()

    internal fun changed(sessionId: String) {
        stream.tryEmit(RuntimeTimelineUpdate(sessionId))
    }

    internal fun committed(sessionId: String, replyId: String, parts: List<ChatMessagePart>) {
        stream.tryEmit(RuntimeTimelineUpdate(sessionId, replyId, parts))
    }
}
