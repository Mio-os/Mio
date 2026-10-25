package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SubagentSettlement
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.SessionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 普通聊天链路落库后的子代理结算：子代理页与主聊天共用 [ChatGenerationHost]，不能只靠
 * [HeadlessTurnRunner] 的派发路径回父级。只回直接父级、只送最终正文（口径同 [SubagentSettlement]）。
 */
internal fun settleSubagentToParent(
    scope: CoroutineScope,
    sessionId: String,
    parts: List<ChatMessagePart>,
    sessions: SessionRepository,
    events: AgentEventBus,
) {
    scope.launch {
        val session = sessions.getById(sessionId) ?: return@launch
        if (session.sessionType != SessionType.SUBAGENT) return@launch
        val parent = session.parentSessionId ?: return@launch
        events.emit(
            SubagentSettlement.event(
                sessionId,
                parent,
                SessionTurnResult(
                    messageId = null,
                    parts = parts,
                    usage = null,
                    status = SessionTurnResult.Status.COMPLETED,
                ),
            ),
        )
    }
}