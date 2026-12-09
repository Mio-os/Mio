package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionResolution
import com.mine.mio.core.domain.session.SessionTaskResolver
import com.mine.mio.core.domain.session.TurnPresenter
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.tool.resolveRunContext
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

// TurnRequest 统一单主循环执行分派层（旧流程图执行模式已退役，所有编排统一走纯 JVM 钩子体系）。
class TurnPipelines(
    private val sendPipeline: SendTurnPipeline,
    private val headless: () -> SubagentTurnRunner,
    private val runner: () -> ChatGenerationRunner,
    private val presenter: TurnPresenter,
    private val sessionRepo: SessionRepository,
    private val resolver: SessionTaskResolver,
    private val messageRepo: MessageRepository,
    private val reload: suspend (String) -> Unit,
    private val errorText: (Throwable) -> String,
    private val onFailure: (sessionId: String, text: String) -> Unit,
    private val prepareUser: UserTurnPreparation? = null,
    private val harnessEvents: com.mine.mio.core.domain.harness.HarnessEventBus? = null,
) : TurnExecutor {

    override suspend fun execute(request: TurnRequest, listener: AgentLoopListener) {
        try {
            when (request) {
                is TurnRequest.Subagent -> headless().execute(request.spec, request.replyId, listener)
                is TurnRequest.Regenerate -> regenerate(request, listener)
                is TurnRequest.Send -> send(request, listener)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            MineLog.w("TurnPipelines", "执行会话请求失败：${request.sessionId}", e)
            val message = errorText(e)
            listener.onTurnFailed(message)
            onFailure(request.sessionId, message)
        }
        if (request !is TurnRequest.Subagent) listener.afterTerminal { status ->
            if (status == com.mine.mio.core.agent.AgentStatus.COMPLETED) {
                harnessEvents?.emit(
                    com.mine.mio.core.domain.harness.HarnessEvents.CONVERSATION_COMPLETED,
                    com.mine.mio.core.domain.harness.ConversationCompletedEvent(
                        sessionId = request.sessionId,
                        source = request.source,
                        context = request.context,
                    ),
                    com.mine.mio.core.domain.harness.HarnessScopeMatch(sessionId = request.sessionId),
                )
            }
        }
    }

    private suspend fun send(input: TurnRequest.Send, listener: AgentLoopListener) {
        val resolution = resolver.resolve(input.sessionId, input.assistantId)
        if (resolution !is SessionResolution.Resolved) {
            if ((resolution as? SessionResolution.Failed)?.reason == SessionResolution.Reason.ASSISTANT_MISSING) {
                listener.onTurnFailed("会话所属的助手已被删除，无法生成回复")
            } else listener.onRunSkipped("SESSION_MISSING", "会话已不存在")
            return
        }
        val request = if (input.prepareUser != null) {
            try {
                checkNotNull(prepareUser).prepare(input, resolution, listener)
            } catch (e: ForegroundCompactionFailedException) {
                listener.onTurnFailed(e.reason)
                onFailure(input.sessionId, e.reason)
                return
            }
        } else input
        val identity = TurnIdentity(
            sessionId = request.sessionId,
            replyId = request.replyId,
            runSource = request.source,
            context = sessionRepo.resolveRunContext(request.sessionId, request.context),
            rootSessionId = request.sessionId,
            userMessageId = request.persistedUserId,
        )
        val config = resolution.config
        if (request.workspaceBindingId != null && request.workspaceBindingId != config.workspaceBindingId) {
            return listener.onRunSkipped("WORKSPACE_CHANGED", "会话已改绑工作区")
        }
        val receipts = sendPipeline.prepareReceipts(request, listener)
        val userId = request.persistedUserId
        val replyId = request.replyId
        if (request.automationTaskId != null || request.context.overrideConfig != null || userId == null || replyId == null) {
            sendPipeline.runSend(request, listener, resolution, receipts)
            return
        }
        val assistant = resolution.assistant
        val aid = request.assistantId
        runner().generateWithPresenter(
            identity = identity,
            presenter = presenter,
            replyId = replyId,
            sessionId = request.sessionId,
            assistant = assistant,
            sessionConfig = config,
            history = receipts?.history ?: request.promptHistory.orEmpty(),
            receiptMessages = receipts?.messages.orEmpty(),
            sessionReminders = request.sessionReminders,
            resumed = request.resumed,
            userInput = request.input,
            modelId = config.chatModelId,
            listener = listener,
            isMainSession = resolution.session.sessionType == SessionType.MAIN,
            sessionRefresher = { sessionRepo.getById(request.sessionId) },
            assistantRefresher = {
                (resolver.resolve(request.sessionId, aid) as? SessionResolution.Resolved)?.assistant
            },
            landInputs = { inputs ->
                sendPipeline.landInputs(request.sessionId, assistant.id.orEmpty(), inputs)
            },
        )
    }

    private suspend fun regenerate(request: TurnRequest.Regenerate, listener: AgentLoopListener) {
        if (request.replyId.isBlank() || request.assistantId.isBlank()) {
            listener.onTurnFailed("重生成请求缺少目标，无法执行")
            return
        }
        val resolution = resolver.resolve(request.sessionId, request.assistantId)
        if (resolution !is SessionResolution.Resolved) {
            if ((resolution as? SessionResolution.Failed)?.reason == SessionResolution.Reason.ASSISTANT_MISSING) {
                listener.onTurnFailed("会话所属的助手已被删除，无法重生成")
            } else listener.onRunSkipped("SESSION_MISSING", "会话已不存在")
            return
        }
        val timeline = messageRepo.getTimeline(request.sessionId).messages
        val targetIndex = timeline.indexOfFirst { it.id == request.targetMessageId }
        if (targetIndex < 0) return listener.onRunSkipped("MESSAGE_MISSING", "原消息已不存在")
        val target = timeline[targetIndex]
        val fromUser = target.role == ChatRole.User
        if (fromUser) {
            messageRepo.resetAfter(target.id)
            reload(request.sessionId)
        }
        sessionRepo.touch(request.sessionId)
        val precedingUserId = (targetIndex - 1 downTo 0)
            .firstOrNull { timeline[it].role == ChatRole.User }
            ?.let { timeline[it].id }
        val identity = TurnIdentity(
            sessionId = request.sessionId,
            replyId = request.replyId,
            runSource = request.source,
            context = sessionRepo.resolveRunContext(request.sessionId, request.context),
            rootSessionId = request.sessionId,
            userMessageId = if (fromUser) target.id else precedingUserId,
        )
        val assistant = resolution.assistant
        runner().generateWithPresenter(
            identity = identity,
            presenter = presenter,
            replyId = request.replyId,
            sessionId = request.sessionId,
            regenerateTargetId = if (fromUser) null else target.id,
            allowSteer = false,
            assistant = assistant,
            sessionConfig = resolution.config,
            modelId = resolution.config.chatModelId,
            history = request.promptHistory,
            userInput = if (fromUser) target.parts else emptyList(),
            listener = listener,
            isMainSession = resolution.session.sessionType == SessionType.MAIN,
            sessionRefresher = { sessionRepo.getById(request.sessionId) },
            assistantRefresher = {
                (resolver.resolve(request.sessionId, request.assistantId) as? SessionResolution.Resolved)?.assistant
            },
            landInputs = { inputs ->
                sendPipeline.landInputs(request.sessionId, assistant.id.orEmpty(), inputs)
            },
        )
    }
}
