package com.mine.mio.core.runtime

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.domain.session.RuntimeTimelineUpdate
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class RuntimeTimeline : RuntimeTimelineUpdates {
    private val stream = MutableSharedFlow<RuntimeTimelineUpdate>(extraBufferCapacity = 256)
    override val updates = stream.asSharedFlow()

    fun changed(sessionId: String) {
        stream.tryEmit(RuntimeTimelineUpdate(sessionId))
    }

    internal fun committed(sessionId: String, message: ChatMessage, slotVersions: List<String>) {
        stream.tryEmit(
            RuntimeTimelineUpdate(
                sessionId = sessionId,
                replyId = message.id,
                parts = message.parts,
                committedMessage = message,
                slotVersions = slotVersions,
            ),
        )
    }
}
