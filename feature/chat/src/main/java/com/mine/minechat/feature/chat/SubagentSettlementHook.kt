package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SubagentSettlement
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.SessionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 普通聊天链路落库后的子代理结算：只回直接父级、只送最终正文（口径同 SubagentSettlement）
internal fun settleSubagentToParent(
    scope: CoroutineScope,
    sessionId: String,
    replyId: String,
    parts: List<ChatMessagePart>,
    sessions: SessionRepository,
    postReceipt: (AgentEvent, String) -> Unit,
) {
    scope.launch {
        val session = sessions.getById(sessionId) ?: return@launch
        if (session.sessionType != SessionType.SUBAGENT) return@launch
        val parent = session.parentSessionId ?: return@launch
        postReceipt(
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
            replyId,
        )
    }
}