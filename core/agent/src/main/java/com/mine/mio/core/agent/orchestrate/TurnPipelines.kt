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
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

// TurnRequest 的可插拔执行体分派层：按 TurnModeRegistry 解析 FREE / FLOW 或扩展执行模式，
// 不再在调度壳内写死具体模式分支或干预实现。
class TurnPipelines(
    private val sendPipeline: SendTurnPipeline,
    private val flowPort: FlowTurnPort,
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
    modeRegistry: TurnModeRegistry? = null,
    private val harnessEvents: com.mine.mio.core.domain.harness.HarnessEventBus? = null,
) : TurnExecutor {

    private val modes: TurnModeRegistry = (modeRegistry ?: TurnModeRegistry()).also { registry ->
        if (registry.resolve(RunMode.FREE) == null) registry.register(FreeModeExecutor())
        if (registry.resolve(RunMode.FLOW) == null) registry.register(FlowModeExecutor())
    }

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
        // 会话回合共用一个提交后出口：FREE/FLOW、重生成与程序化续轮都只检查一次。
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
        val request = if (input.prepareUser != null) checkNotNull(prepareUser).prepare(input, resolution) else input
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
        val isolatedAutomation = request.automationTaskId != null || request.context.automationTaskId != null || request.context.overrideConfig != null
        val targetMode = if (isolatedAutomation) RunMode.FREE else config.runMode
        val executor = modes.resolve(targetMode) ?: modes.resolve(RunMode.FREE)
            ?: error("未注册执行模式：$targetMode")
        executor.executeSend(TurnSendContext(request, listener, identity, resolution, receipts))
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
        val executor = modes.resolve(resolution.config.runMode) ?: modes.resolve(RunMode.FREE)
            ?: error("未注册执行模式：${resolution.config.runMode}")
        executor.executeRegenerate(TurnRegenerateContext(request, listener, resolution, timeline, targetIndex))
    }

    private inner class FreeModeExecutor : TurnModeExecutor {
        override val mode: RunMode = RunMode.FREE

        override suspend fun executeSend(context: TurnSendContext) {
            val request = context.request
            val userId = request.persistedUserId
            val replyId = request.replyId
            if (request.automationTaskId != null || request.context.overrideConfig != null || userId == null || replyId == null) {
                sendPipeline.runSend(request, context.listener, context.resolution, context.receipts)
                return
            }
            val assistant = context.resolution.assistant
            val config = context.resolution.config
            val aid = request.assistantId
            runner().generateWithPresenter(
                identity = context.identity,
                presenter = presenter,
                replyId = replyId,
                sessionId = request.sessionId,
                assistant = assistant,
                sessionConfig = config,
                history = context.receipts?.history ?: request.promptHistory.orEmpty(),
                receiptMessages = context.receipts?.messages.orEmpty(),
                sessionReminders = request.sessionReminders,
                resumed = request.resumed,
                userInput = request.input,
                modelId = config.chatModelId,
                listener = context.listener,
                isMainSession = context.resolution.session.sessionType == SessionType.MAIN,
                sessionRefresher = { sessionRepo.getById(request.sessionId) },
                assistantRefresher = {
                    (resolver.resolve(request.sessionId, aid) as? SessionResolution.Resolved)?.assistant
                },
                landInputs = { inputs ->
                    sendPipeline.landInputs(request.sessionId, assistant.id.orEmpty(), inputs)
                },
            )
        }

        override suspend fun executeRegenerate(context: TurnRegenerateContext) {
            val request = context.request
            val timeline = context.timeline
            val target = timeline[context.targetIndex]
            val fromUser = target.role == ChatRole.User
            if (fromUser) {
                messageRepo.resetAfter(target.id)
                reload(request.sessionId)
            }
            sessionRepo.touch(request.sessionId)
            val precedingUserId = (context.targetIndex - 1 downTo 0)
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
            val assistant = context.resolution.assistant
            runner().generateWithPresenter(
                identity = identity,
                presenter = presenter,
                replyId = request.replyId,
                sessionId = request.sessionId,
                regenerateTargetId = if (fromUser) null else target.id,
                allowSteer = false,
                assistant = assistant,
                sessionConfig = context.resolution.config,
                modelId = context.resolution.config.chatModelId,
                history = request.promptHistory,
                userInput = if (fromUser) target.parts else emptyList(),
                listener = context.listener,
                isMainSession = context.resolution.session.sessionType == SessionType.MAIN,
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

    private inner class FlowModeExecutor : TurnModeExecutor {
        override val mode: RunMode = RunMode.FLOW

        override suspend fun executeSend(context: TurnSendContext) {
            flowPort.execute(context.request, context.listener, context.identity, context.resolution, replay = null, receipts = context.receipts)
        }

        override suspend fun executeRegenerate(context: TurnRegenerateContext) {
            val request = context.request
            val timeline = context.timeline
            val target = timeline[context.targetIndex]
            val fromUser = target.role == ChatRole.User
            val userIndex = if (fromUser) context.targetIndex else (context.targetIndex - 1 downTo 0).firstOrNull {
                timeline[it].role == ChatRole.User
            } ?: -1
            if (userIndex < 0) {
                context.listener.onTurnFailed("找不到这条回复对应的原始用户消息，无法重跑流程")
                return
            }
            val user = timeline[userIndex]
            val previousReply = if (fromUser) {
                timeline.getOrNull(userIndex + 1)?.takeIf { it.role == ChatRole.Assistant }
            } else target
            val send = TurnRequest.Send(
                sessionId = request.sessionId,
                input = user.parts,
                source = request.source,
                replyId = request.replyId,
                persistedUserId = user.id,
                promptHistory = timeline.take(userIndex),
                assistantId = request.assistantId,
            )
            val identity = TurnIdentity(
                request.sessionId,
                request.replyId,
                request.source,
                request.sessionId,
                context = sessionRepo.resolveRunContext(request.sessionId, request.context),
            )
            flowPort.execute(send, context.listener, identity, context.resolution, FlowReplay(previousReply?.id), receipts = null)
        }
    }
}
