package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentPresentation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

internal class KernelEventProjection(
    presentation: AgentPresentation,
    private val writer: ChatTimelineWriter,
    errorEvents: MutableSharedFlow<String>,
    scope: CoroutineScope,
    scopedSessionId: String? = null,
    onEnded: suspend (String) -> Unit = {},
) {
    init {
        scope.launch {
            presentation.events.collect { event ->
                if (scopedSessionId != null && event.sessionId != scopedSessionId) return@collect
                when (event) {
                    is AgentDisplayEvent.Started -> anchor(event.sessionId, event.replyId)
                    is AgentDisplayEvent.Ended -> {
                        onEnded(event.sessionId)
                        event.replyId?.let(writer::remove)
                    }
                    is AgentDisplayEvent.Parts -> {
                        val id = anchor(event.sessionId, event.replyId) ?: return@collect
                        writer.updateParts(id, event.parts)
                    }
                    is AgentDisplayEvent.Stats -> {
                        val id = anchor(event.sessionId, event.replyId) ?: return@collect
                        writer.updateLiveStats(id, event.usage, event.stats)
                    }
                    is AgentDisplayEvent.Failed -> if (event.runId == null) errorEvents.tryEmit(event.message)
                }
            }
        }
    }

    private fun anchor(sessionId: String, replyId: String?): String? {
        val id = replyId ?: return writer.liveFor(sessionId)?.replyId
        if (writer.live(id) == null) writer.register(replyId = id, sessionId = sessionId, assistantId = "")
        return id
    }
}
