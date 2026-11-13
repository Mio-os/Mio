package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionResolution
import com.mine.minechat.core.domain.session.SessionTaskResolver
import com.mine.minechat.core.domain.session.TurnPresenter
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RunMode
import kotlinx.coroutines.CancellationException

// TurnRequest 的执行体分派层（服务化方案 T9.3 TurnPipelines，自 feature:chat ChatTurnExecutor 整体随迁；
// Regenerate 管道本体随本类入住 core）：按请求分派到 Send（UI 主路径 / 程序化完整管道）、
// Regenerate（助手目标原位替换 / 用户目标删下游重答）、Subagent（SubagentTurnRunner）。
// 身份即数据：每条路径从 TurnRequest 构造 TurnIdentity 显式下传——重生成/流程节点与主发送同一条身份通道。
// UI 缝全注入：presenter（表现层端口）/ reload（UI 缓存刷新）/ errorText（失败文案映射）/ onFailure（回音分流）。
class TurnPipelines(
    // Send(程序化) 管道：runSend 全管道 + landSteer 段切换共用。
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
            onFailure(request.sessionId, errorText(e))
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
                flowPort.execute(request, listener, identity)
            } else {
                sendPipeline.runSend(request, listener)
            }
            return
        }
        // UI 主路径：提交前已完成——只剩生成本体；助手解析走内核解析口（显式 id）。
        // 失败分流：会话没了 = 静默（删会话的取消语义）；助手缺/失 = 可读失败——
        // 用户行已落库，静默等于消息石沉大海（run 还被记成 COMPLETED）。
        val aid = request.assistantId
        if (aid == null) {
            listener.onTurnFailed("会话缺少助手归属，无法生成回复")
            return
        }
        val resolution = resolver.resolve(request.sessionId, aid)
        if (resolution !is SessionResolution.Resolved) {
            if ((resolution as? SessionResolution.Failed)?.reason == SessionResolution.Reason.ASSISTANT_MISSING) {
                listener.onTurnFailed("会话所属的助手已被删除，无法生成回复")
            }
            return
        }
        val assistant = resolution.assistant
        if (session.config?.runMode == RunMode.FLOW) {
            flowPort.execute(request, listener, identity)
            return
        }
        runner().generateWithPresenter(
            identity = identity,
            presenter = presenter,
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
            // 每步现读助手行——角色卡/背景改动下一个请求即生效（助手被删 = null ⇒ 回落冻结快照）
            assistantRefresher = {
                (resolver.resolve(request.sessionId, aid) as? SessionResolution.Resolved)?.assistant
            },
            // 步边界插话轮内注入（regenerate 路径刻意不接：回退收段语义，宿主轮末投递）
            landSteer = { steers ->
                sendPipeline.landSteer(request.sessionId, assistant.id.orEmpty(), steers)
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
            }
            return
        }
        val session = resolution.session
        val assistant = resolution.assistant
        // 目标行从库里解析（角色决定分支；UI 侧已用快照做过前置校验，这里再验一次防中途被删）
        val target = messageRepo.getTimeline(request.sessionId).messages
            .firstOrNull { it.id == request.targetMessageId } ?: return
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
                    presenter.persistReply(request.replyId, request.sessionId, target.id, p, modelId, usage, lastUsage, stats, startedAt, finishedAt)
                } else {
                    presenter.persistRegenerate(request.replyId, request.sessionId, target.id, p, modelId, usage, lastUsage, stats, startedAt, finishedAt)
                }
            },
            // 流式渲染走投影层（kernel.events → 表现层投影）
            onDelta = { },
            listener = listener,
            // 重生成轮同样每步现读会话行
            sessionRefresher = { sessionRepo.getById(request.sessionId) },
            // 重生成轮同样每步现读助手行（角色卡改动下一个请求即生效）
            assistantRefresher = {
                (resolver.resolve(request.sessionId, request.assistantId) as? SessionResolution.Resolved)?.assistant
            },
        )
    }
}
