package com.mine.mio.core.repository

import com.mine.mio.core.domain.session.SessionTrace
import com.mine.mio.core.domain.session.ReplyCommitActions
import com.mine.mio.core.model.ChatMessage
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.put

internal suspend fun ChatMessage.recordCommitted(sessionId: String): ChatMessage = apply {
    val trace = coroutineContext[SessionTrace]?.takeIf { it.sessionId == sessionId } ?: return@apply
    val committed = {
        trace.event("message/committed") {
            put("messageId", id); put("role", role.name); put("slotId", slotId); put("slotOrder", slotOrder); put("source", source)
        }
    }
    val actions = coroutineContext[ReplyCommitActions]
    if (actions == null) committed() else actions.add(committed)
}
