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
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

// TurnRequest 的执行体分派层（服务化方案 T9.3 TurnPipelines，自 feature:chat ChatTurnExecutor 整体随迁；
// Regenerate 管道本体随本类入住 core）：按请求分派到 Send（UI 主路径 / 程序化完整管道）、
// Regenerate（助手目标原位替换 / 用户目标删下游重答）、Subagent（SubagentTurnRunner）。
// 身份即数据：每条路径从 TurnRequest 构造 TurnIdentity 显式下传——重生成/流程节点与主发送同一条身份通道。
// UI 缝全注入：presenter（表现层端口）/ reload（UI 缓存刷新）/ errorText（失败文案映射）/ onFailure（回音分流）。
class TurnPipelines(
    // 程序化发送与步边界输入的落库共用同一管道。
    private val sendPipeline: SendTurnPipeline,
    // FLOW 执行口（T9.3 只接口化；实现留宿主侧 FlowTurnService）。
    private val flowPort: FlowTurnPort,
    // 子代理执行体：宿主惰性取，首次真正派发时才解析。
    private val headless: () -> SubagentTurnRunner,
    private val runner: () -> ChatGenerationRunner,
    private val presenter: TurnPresenter,
    private val sessionRepo: SessionRepository,
    // 会话任务解析口（T9.1）：会话 + 助手统一解析；失败静默返回（与旧逐仓直查同语义）。
    private val resolver: SessionTaskResolver,
    private val messageRepo: MessageRepository,
    // 重生成用户目标分支：resetAfter 后刷新 UI 缓存（宿主注入）。
    private val reload: suspend (String) -> Unit,
    // 生成失败文案（宿主注入 UI 文案映射；core 只带事实不带文案）。
    private val errorText: (Throwable) -> String,
    // 失败回音（宿主注入：看得见 → Snackbar；看不见 → 失败通知）。
    private val onFailure: (sessionId: String, text: String) -> Unit,
    private val prepareUser: UserTurnPreparation? = null,
    private val onConversationCompleted: (String) -> Unit = {},
) : TurnExecutor {

    override suspend fun execute(request: TurnRequest, listener: AgentLoopListener) {
        try {
            suspend fun dispatch() = when (request) {
                is TurnRequest.Subagent -> headless().execute(request.spec, request.replyId, listener)
                is TurnRequest.Regenerate -> regenerate(request, listener)
                is TurnRequest.Send -> send(request, listener)
            }
            val manual = request.source == com.mine.mio.core.model.RunSource.USER &&
                request.context.userInitiated && request.context.automationTaskId == null && request.context.overrideConfig == null &&
                (request is TurnRequest.Regenerate || request is TurnRequest.Send && request.automationTaskId == null)
            val session = if (manual) sessionRepo.getById(request.sessionId) else null
            val stages = session?.takeIf { it.sessionType == com.mine.mio.core.model.SessionType.MAIN }
                ?.config?.runInterventions.orEmpty()
            if (stages.isEmpty()) dispatch() else kotlinx.coroutines.withContext(
                MainInterventionPlan(stages, listener.executionId),
            ) { dispatch() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            MineLog.w("TurnPipelines", "执行会话请求失败：${request.sessionId}", e)
            val message = errorText(e)
            listener.onTurnFailed(message)
            onFailure(request.sessionId, message)
        }
        // 会话回合共用一个提交后出口：FREE/FLOW、重生成与程序化续轮都只检查一次。
        // Subagent 由其任务所有者结算；失败、取消与跳过不自动重放任务。
        if (request !is TurnRequest.Subagent) listener.afterTerminal { status ->
            if (status == com.mine.mio.core.agent.AgentStatus.COMPLETED) onConversationCompleted(request.sessionId)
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
        val replyId = request.replyId
        val userId = request.persistedUserId
        // 本轮身份：会话 + 终稿锚 + 唤醒源；根会话 = 自身（主聊天）
        val identity = TurnIdentity(
            sessionId = request.sessionId,
            replyId = replyId,
            runSource = request.source,
            context = sessionRepo.resolveRunContext(request.sessionId, request.context),
            rootSessionId = request.sessionId,
            userMessageId = userId,
        )
        val aid = request.assistantId
        val assistant = resolution.assistant
        val config = resolution.config
        if (request.workspaceBindingId != null && request.workspaceBindingId != config.workspaceBindingId) {
            return listener.onRunSkipped("WORKSPACE_CHANGED", "会话已改绑工作区")
        }
        val receipts = sendPipeline.prepareReceipts(request, listener)
        // 一次解析、一次分派；两个执行体都消费同一个快照，不在入口重新查执行模式。
        if (config.runMode == RunMode.FLOW && request.automationTaskId == null && request.context.automationTaskId == null && request.context.overrideConfig == null) {
            flowPort.execute(request, listener, identity, resolution, replay = null, receipts = receipts)
            return
        }
        if (request.automationTaskId != null || request.context.overrideConfig != null || userId == null || replyId == null) {
            sendPipeline.runSend(request, listener, resolution, receipts)
            return
        }
        runner().generateWithPresenter(
            identity = identity,
            presenter = presenter,
            replyId = replyId,
            sessionId = request.sessionId,
            userId = receipts?.parentId ?: userId,
            assistant = assistant,
            sessionConfig = config,
            history = receipts?.history ?: request.promptHistory.orEmpty(),
            receiptMessages = receipts?.messages.orEmpty(),
            userInput = request.input,
            modelId = config.chatModelId,
            listener = listener,
            // 每步现读整个会话行——中途改模型/配置/工具下一步立刻生效
            sessionRefresher = { sessionRepo.getById(request.sessionId) },
            // 每步现读助手行——角色卡/背景改动下一个请求即生效（助手被删 = null ⇒ 回落冻结快照）
            assistantRefresher = {
                (resolver.resolve(request.sessionId, aid) as? SessionResolution.Resolved)?.assistant
            },
            landInputs = { inputs ->
                sendPipeline.landInputs(request.sessionId, assistant.id.orEmpty(), inputs, runId = listener.executionId ?: replyId)
            },
        )
    }

    // Regenerate 管道（T9.3 随分派层入住 core）：目标行角色分派——
    // user = resetAfter 删下游重答（新回复 parentId = 本版本行 = 分叉树锚点）/ assistant = 原位替换新版本。
    private suspend fun regenerate(request: TurnRequest.Regenerate, listener: AgentLoopListener) {
        if (request.replyId.isBlank() || request.assistantId.isBlank()) {
            listener.onTurnFailed("重生成请求缺少目标，无法执行")
            return
        }
        // 会话 + 助手经解析口一次拿全：会话缺 = 静默（删会话语义）；助手缺 = 可读失败——
        // 用户点了重生成却什么都不发生，是最典型的「哑死」。
        val resolution = resolver.resolve(request.sessionId, request.assistantId)
        if (resolution !is SessionResolution.Resolved) {
            if ((resolution as? SessionResolution.Failed)?.reason == SessionResolution.Reason.ASSISTANT_MISSING) {
                listener.onTurnFailed("会话所属的助手已被删除，无法重生成")
            } else listener.onRunSkipped("SESSION_MISSING", "会话已不存在")
            return
        }
        val assistant = resolution.assistant
        val timeline = messageRepo.getTimeline(request.sessionId).messages
        val targetIndex = timeline.indexOfFirst { it.id == request.targetMessageId }
        if (targetIndex < 0) return listener.onRunSkipped("MESSAGE_MISSING", "原消息已不存在")
        val target = timeline[targetIndex]
        if (resolution.config.runMode == RunMode.FLOW) {
            replayFlow(request, listener, resolution, timeline, targetIndex)
            return
        }
        val fromUser = target.role == ChatRole.User
        if (fromUser) {
            // 用户目标：先清本版本分支的下游再重答（新回复 parentId = 本版本行 = 分叉树锚点）
            messageRepo.resetAfter(target.id)
            reload(request.sessionId)
        }
        sessionRepo.touch(request.sessionId)
        // 重生成轮的身份与主发送同一条通道（身份即数据——此路径原先无身份，goal/schedule 类工具曾恒报缺上下文）
        val identity = TurnIdentity(
            sessionId = request.sessionId,
            replyId = request.replyId,
            runSource = request.source,
            context = sessionRepo.resolveRunContext(request.sessionId, request.context),
            rootSessionId = request.sessionId,
            userMessageId = if (fromUser) target.id else target.parentId,
        )
        runner().generateWithPresenter(
            identity = identity,
            presenter = presenter,
            replyId = request.replyId,
            sessionId = request.sessionId,
            userId = identity.userMessageId,
            regenerateTargetId = if (fromUser) null else target.id,
            allowSteer = false,
            assistant = assistant,
            sessionConfig = resolution.config,
            modelId = resolution.config.chatModelId,
            history = request.promptHistory,
            userInput = if (fromUser) target.parts else emptyList(),
            listener = listener,
            // 重生成轮同样每步现读会话行
            sessionRefresher = { sessionRepo.getById(request.sessionId) },
            // 重生成轮同样每步现读助手行（角色卡改动下一个请求即生效）
            assistantRefresher = {
                (resolver.resolve(request.sessionId, request.assistantId) as? SessionResolution.Resolved)?.assistant
            },
            landInputs = { inputs ->
                sendPipeline.landInputs(request.sessionId, assistant.id.orEmpty(), inputs, runId = listener.executionId ?: request.replyId)
            },
        )
    }

    private suspend fun replayFlow(
        request: TurnRequest.Regenerate,
        listener: AgentLoopListener,
        resolution: SessionResolution.Resolved,
        timeline: List<ChatMessage>,
        targetIndex: Int,
    ) {
        val target = timeline[targetIndex]
        val fromUser = target.role == ChatRole.User
        val userIndex = if (fromUser) targetIndex else timeline.indexOfFirst {
            it.id == target.parentId && it.role == ChatRole.User
        }
        if (userIndex < 0) {
            listener.onTurnFailed("找不到这条回复对应的原始用户消息，无法重跑流程")
            return
        }
        val user = timeline[userIndex]
        val previousReply = if (fromUser) {
            timeline.getOrNull(userIndex + 1)?.takeIf { it.parentId == user.id && it.role == ChatRole.Assistant }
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
        val identity = TurnIdentity(request.sessionId, request.replyId, request.source, request.sessionId, context = sessionRepo.resolveRunContext(request.sessionId, request.context))
        flowPort.execute(send, listener, identity, resolution, FlowReplay(previousReply?.id), receipts = null)
    }
}
