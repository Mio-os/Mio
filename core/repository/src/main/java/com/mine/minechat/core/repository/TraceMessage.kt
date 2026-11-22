package com.mine.minechat.core.repository

import com.mine.minechat.core.domain.session.SessionTrace
import com.mine.minechat.core.domain.session.ReplyCommitActions
import com.mine.minechat.core.model.ChatMessage
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.put

internal suspend fun ChatMessage.recordCommitted(sessionId: String): ChatMessage = apply {
    val trace = coroutineContext[SessionTrace]?.takeIf { it.sessionId == sessionId } ?: return@apply
    val committed = {
        trace.event("message/committed") {
            put("messageId", id); put("role", role.name); put("parentId", parentId); put("source", source)
        }
    }
    val actions = coroutineContext[ReplyCommitActions]
    if (actions == null) committed() else actions.add(committed)
}
