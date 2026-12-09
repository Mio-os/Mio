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
import com.mine.mio.core.kernel.InteractiveResult
import com.mine.mio.core.kernel.RejectReason
import com.mine.mio.core.kernel.RunState
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import java.util.UUID

class RuntimeSessionSend(
    private val runtime: AgentRuntime,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val configs: com.mine.mio.core.domain.repository.ConfigRepository? = null,
) : SessionSendCommands {
    override suspend fun create(input: NewChat): ChatSession {
        runtime.awaitReady()
        val baseConfig = configs?.global() ?: SessionConfig()
        val explicitAssistantId = input.assistantId.trim()
        val assistant = when {
            explicitAssistantId.isNotBlank() ->
                requireNotNull(assistants.getById(explicitAssistantId)) { "当前助手已不存在，请重新选择" }
            baseConfig.defaultAssistantId.isNotBlank() ->
                assistants.getById(baseConfig.defaultAssistantId.trim())
            else -> null
        }
        val resolvedModelId = input.modelId.trim()
            .ifBlank { baseConfig.chatModelId.trim() }
            .ifBlank { null }
        return sessions.createSession(ChatSession(
            id = UUID.randomUUID().toString(),
            title = "",
            assistantId = assistant?.id.orEmpty(),
            modelId = resolvedModelId,
        )) { config ->
            val draft = input.workspace ?: return@createSession config
            config.copy(
                workspaceId = draft.workspaceId.ifBlank { config.workspaceId },
                workenvId = draft.workenvId.ifBlank { config.workenvId },
                workspaceContext = draft.workspaceContext,
                workspaceBindingId = draft.workspaceBindingId,
                workspaceCwd = draft.workspaceCwd,
            )
        }
    }

    override suspend fun send(input: SendChat): SendChatResult {
        if (input.parts.isEmpty()) return SendChatResult.Rejected("请输入消息")
        val kernel = runtime.kernel
        val sid = input.sessionId ?: create(input.newChat).id
        var rejectMessage: String? = null
        val result = kernel.runInteractive(sid, input.requestId) {
            runtime.awaitReady()
            if (sessions.getById(sid) == null) {
                rejectMessage = "会话已不存在"
                return@runInteractive null
            }
            buildRequest(sid, input)
        }
        return when (result) {
            is InteractiveResult.Started -> SendChatResult.Accepted(sid, result.runId.value, queued = false)
            is InteractiveResult.Rejected -> when (result.reason) {
                RejectReason.BUSY -> {
                    runtime.awaitReady()
                    if (sessions.getById(sid) == null) return SendChatResult.Rejected("会话已不存在")
                    val run = kernel.submit(buildRequest(sid, input))
                    SendChatResult.Accepted(sid, run.value, kernel.getRun(run)?.state == RunState.QUEUED)
                }
                RejectReason.SUSPENDED -> SendChatResult.Rejected("正在切换工作区，请稍后重试。")
                RejectReason.CANCELLED_BY_STOP -> SendChatResult.Rejected("已停止")
                RejectReason.DESTROYED, RejectReason.NOTHING_TO_RUN ->
                    SendChatResult.Rejected(rejectMessage ?: "会话已不存在")
            }
        }
    }

    private suspend fun buildRequest(sessionId: String, input: SendChat): TurnRequest.Send = TurnRequest.Send(
        sessionId = sessionId,
        input = input.parts,
        source = RunSource.USER,
        replyId = input.requestId,
        context = sessions.userRunContext(sessionId),
        prepareUser = UserSendPreparation(input.messageId, input.greeting),
    )
}
