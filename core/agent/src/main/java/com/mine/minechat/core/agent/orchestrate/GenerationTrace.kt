package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.domain.session.SessionTrace
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.session.SessionRecorder
import kotlin.coroutines.CoroutineContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun generationTrace(
    context: CoroutineContext, recorder: SessionRecorder, listener: AgentLoopListener,
    session: String, identity: () -> TurnIdentity,
): SessionTrace {
    val parent = context[SessionTrace]?.takeIf { it.sessionId == session } ?: SessionTrace(session,
        { type, payload -> recorder.custom(session, type, payload) },
        { buildJsonObject { put("runId", listener.executionId) } })
    return parent.child {
        val current = identity()
        buildJsonObject {
            put("userMessageId", current.userMessageId)
            put("replyId", current.replyId)
            put("flowTaskId", current.flowTaskId)
            put("source", current.runSource?.name)
        }
    }
}
