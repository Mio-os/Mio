package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.UserSendPreparation
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.domain.tool.userRunContext
import com.mine.mio.core.kernel.RunState
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import java.util.UUID

class RuntimeSessionSend(
    private val runtime: AgentRuntime,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
) : SessionSendCommands {
    override suspend fun create(input: NewChat): ChatSession {
        runtime.awaitReady()
        val assistant = requireNotNull(assistants.getById(input.assistantId)) { "当前助手已不存在，请重新选择" }
        return sessions.createSession(ChatSession(
            id = UUID.randomUUID().toString(),
            title = "",
            assistantId = assistant.id,
            modelId = input.modelId.ifBlank { assistant.modelId }.ifBlank { null },
            config = SessionConfig.of(assistant),
        )) { config ->
            val draft = input.workspace ?: return@createSession config
            config.copy(
                workenvId = draft.workenvId,
                workspaceContext = draft.workspaceContext,
                workspaceBindingId = draft.workspaceBindingId,
                workspaceCwd = draft.workspaceCwd,
            )
        }
    }

    override suspend fun send(input: SendChat): SendChatResult {
        if (input.parts.isEmpty()) return SendChatResult.Rejected("请输入消息")
        val kernel = runtime.kernel
        val sid = input.sessionId
        // 先为已有会话占位，准备期间到达的下一条输入才能按点击顺序开轮。
        val reserved = sid?.takeIf { kernel.reserveUserSend(it, input.requestId) }
        try {
            runtime.awaitReady()
            val session = if (sid == null) create(input.newChat) else {
                sessions.getById(sid) ?: return SendChatResult.Rejected("会话已不存在")
            }
            val context = sessions.userRunContext(session.id)
            val request = TurnRequest.Send(
                session.id, input.parts, RunSource.USER, replyId = input.requestId, context = context,
                prepareUser = UserSendPreparation(input.messageId, input.greeting),
            )
            if (kernel.isSendHeld(session.id)) kernel.observe(session.id).value.activeRunId?.let { kernel.await(it) }
            val run = kernel.submit(request)
            return SendChatResult.Accepted(session.id, run.value, kernel.getRun(run)?.state == RunState.QUEUED)
        } finally {
            if (reserved != null) kernel.releaseUserSend(reserved, input.requestId)
        }
    }
}
