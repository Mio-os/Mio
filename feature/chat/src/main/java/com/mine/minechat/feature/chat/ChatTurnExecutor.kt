package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.orchestrate.ChatGenerationRunner
import com.mine.minechat.core.agent.orchestrate.generateWithPresenter
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionResolution
import com.mine.minechat.core.domain.session.SessionTaskResolver
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RunMode
import kotlinx.coroutines.CancellationException

// TurnRequest 的唯一执行体（宿主注入 kernel.executor）：按请求分派到 Send（UI 主路径/程序化完整管道）、
// Regenerate（助手目标原位替换/用户目标删下游重答）、Subagent（HeadlessTurnRunner）；失败回音走 onFailure，取消原样上抛。
// 身份即数据：每条路径从 TurnRequest 构造 TurnIdentity 显式下传——重生成/流程节点与主发送同一条身份通道。
internal class ChatTurnExecutor(
    // Send(程序化) 管道（T9.3 本体已随迁 core）：runSend 全管道 + landSteer 段切换共用。
    private val sendPipeline: com.mine.minechat.core.agent.orchestrate.SendTurnPipeline,
    private val flowService: FlowTurnService,
    // 子代理执行体：Koin 惰性取，首次真正派发时才解析
    private val headless: () -> HeadlessTurnRunner,
    private val runner: () -> ChatGenerationRunner,
    private val writer: ChatTimelineWriter,
    private val sessionRepo: SessionRepository,
    // 会话任务解析口（T9.1）：会话 + 助手统一解析；失败静默返回（与旧逐仓直查同语义）。
    private val resolver: SessionTaskResolver,
    private val messageRepo: MessageRepository,
    private val sessions: ChatSessionManager,
    // 失败回音（宿主注入：看得见 → errorEvents；看不见 → 失败通知）
    private val onFailure: (sessionId: String, text: String) -> Unit,
) : TurnExecutor {

    override suspend fun execute(request: TurnRequest, listener: AgentLoopListener) {
        try {
            when (request) {
                is TurnRequest.Subagent -> headless().execute(request.spec, listener)
                is TurnRequest.Regenerate -> regenerate(request, listener)
                is TurnRequest.Send -> send(request, listener)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            onFailure(request.sessionId, generationErrorText(e))
        }
    }

    private suspend fun send(request: TurnRequest.Send, listener: AgentLoopListener) {
        val session = sessionRepo.getById(request.sessionId) ?: return
        val replyId = request.replyId
        val userId = request.persistedUserId
        // 本轮身份：会话 + 终稿锚 + 唤醒源；根会话 = 自身（主聊天）
        val identity = TurnIdentity(
            sessionId = request.sessionId,
            replyId = replyId,
            runSource = request.source,
            rootSessionId = request.sessionId,
        )
        if (userId == null || replyId == null) {
            // 程序化/外部：完整管道（FLOW 下 FlowTurnService 自己落用户行；FREE 走程序化管道）
            if (session.config?.runMode == RunMode.FLOW) {
                flowService.execute(request, listener, identity)
            } else {
                sendPipeline.runSend(request, listener)
            }
            return
        }
        // UI 主路径：提交前已完成——只剩生成本体；助手解析走内核解析口（显式 id，缺/失 = 不生成）
        val aid = request.assistantId ?: return
        val resolution = resolver.resolve(request.sessionId, aid)
        if (resolution !is SessionResolution.Resolved) return
        val assistant = resolution.assistant
        if (session.config?.runMode == RunMode.FLOW) {
            flowService.execute(request, listener, identity)
            return
        }
        runner().generateWithPresenter(
            identity = identity,
            presenter = writer,
            replyId = replyId,
            sessionId = request.sessionId,
            userId = userId,
            assistant = assistant,
            sessionConfig = session.config,
            history = request.promptHistory ?: emptyList(),
            userInput = request.input,
            modelId = session.modelId,
            listener = listener,
            // 每步现读整个会话行——中途改模型/配置/工具下一步立刻生效
            sessionRefresher = { sessionRepo.getById(request.sessionId) },
            // 步边界插话轮内注入（regenerate 路径刻意不接：回退收段语义，宿主轮末投递）
            landSteer = { steers ->
                sendPipeline.landSteer(request.sessionId, assistant.id.orEmpty(), steers)
            },
        )
    }

    private suspend fun regenerate(request: TurnRequest.Regenerate, listener: AgentLoopListener) {
        if (request.replyId.isBlank() || request.assistantId.isBlank()) return
        // 会话 + 助手经解析口一次拿全（失败静默返回，与旧逐仓直查同语义）
        val resolution = resolver.resolve(request.sessionId, request.assistantId)
        if (resolution !is SessionResolution.Resolved) return
        val session = resolution.session
        val assistant = resolution.assistant
        // 目标行从库里解析（角色决定分支；UI 侧已用快照做过前置校验，这里再验一次防中途被删）
        val target = messageRepo.getTimeline(request.sessionId).messages
            .firstOrNull { it.id == request.targetMessageId } ?: return
        val fromUser = target.role == ChatRole.User
        if (fromUser) {
            // 用户目标：先清本版本分支的下游再重答（新回复 parentId = 本版本行 = 分叉树锚点）
            messageRepo.resetAfter(target.id)
            sessions.reload(request.sessionId)
        }
        sessionRepo.touch(request.sessionId)
        // 重生成轮的身份与主发送同一条通道（身份即数据——此路径原先无身份，goal/schedule 类工具曾恒报缺上下文）
        val identity = TurnIdentity(
            sessionId = request.sessionId,
            replyId = request.replyId,
            runSource = request.source,
            rootSessionId = request.sessionId,
        )
        runner().generate(
            identity = identity,
            assistant = assistant,
            // 会话 config 快照：生成零引用；null = 哨兵，effectiveConfig 内回退一次
            sessionConfig = session.config,
            sessionModelId = session.modelId,
            history = request.promptHistory,
            userInput = if (fromUser) target.parts else emptyList(),
            // 轮相位事实经 listener 报内核
            onFirstToken = { },
            onRoundAwaiting = { },
            persist = { p, modelId, usage, lastUsage, stats, startedAt, finishedAt ->
                if (fromUser) {
                    writer.persistReply(request.replyId, request.sessionId, target.id, p, modelId, usage, lastUsage, stats, startedAt, finishedAt)
                } else {
                    writer.persistRegenerate(request.replyId, request.sessionId, target.id, p, modelId, usage, lastUsage, stats, startedAt, finishedAt)
                }
            },
            // 流式渲染走投影层（kernel.events → KernelEventProjection → writer）
            onDelta = { },
            listener = listener,
            // 重生成轮同样每步现读会话行
            sessionRefresher = { sessionRepo.getById(request.sessionId) },
        )
    }
}
