package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.kernel.TurnExecutor
import com.mine.minechat.core.kernel.TurnRequest
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RunMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * P7 收官：[TurnRequest] 的**唯一执行体**（宿主装配期注入 `kernel.executor`）。
 * 内核只排队/串行/取消/记账；这里按请求种类分派到四条管道：
 * - **Send(persistedUserId != null)**：UI 主路径——⑥⑧⑨⑩ 已在提交前完成，只剩生成本体
 *   （FREE = generateWithWriter；FLOW = FlowTurnService，派发上下文在此挂）；
 * - **Send(persistedUserId == null)**：程序化/外部——完整管道（解析→压缩→落用户行→生成→落回复）；
 * - **Regenerate**：重生成两分支（助手目标 = 同组新版本原位替换；用户目标 = 删本版本分支下游重答）；
 * - **Subagent**：子代理回合（HeadlessTurnRunner 管道 + 结算回调）。
 *
 * 失败回音统一走 [onFailure]（看得到 → Snackbar；看不到 → 通知）——与旧 `launcher.runFor` 同语义；
 * 程序化管道内部自带的 `listener.onTurnFailed`（→ 事件流 → Snackbar）语义不变。
 * 取消语义：CancellationException 原样上抛（内核记 CANCELLED）。
 */
internal class ChatTurnExecutor(
    private val programmatic: ChatProgrammaticTurns,
    private val flowService: FlowTurnService,
    /** 子代理执行体：Koin 惰性取（装配期直取会撞「host 构造中」环——首次真正派发时才解析）。 */
    private val headless: () -> HeadlessTurnRunner,
    private val runner: () -> ChatGenerationRunner,
    private val writer: ChatTimelineWriter,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val messageRepo: MessageRepository,
    private val sessions: ChatSessionManager,
    /** 失败回音（宿主注入：看得见 → errorEvents；看不见 → 失败通知）。 */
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
        if (userId == null || replyId == null) {
            // 程序化/外部：完整管道（FLOW 下 FlowTurnService 自己落用户行；FREE 走程序化管道）
            if (session.config?.runMode == RunMode.FLOW) {
                flowService.execute(request, listener)
            } else {
                programmatic.runSend(request, listener)
            }
            return
        }
        // UI 主路径：⑥⑧⑨⑩ 提交前已完成——只剩生成本体
        val assistant = request.assistantId?.let { assistantRepo.getById(it) } ?: return
        if (session.config?.runMode == RunMode.FLOW) {
            // 派发上下文：本轮生成在哪条会话里干活、终稿锚是谁——agent_run 从这里读归属（与旧 ⑪ 同律）
            withContext(AgentSessionContext(request.sessionId, replyId)) {
                flowService.execute(request, listener)
            }
            return
        }
        runner().generateWithWriter(
            writer = writer,
            replyId = replyId,
            sessionId = request.sessionId,
            userId = userId,
            assistant = assistant,
            sessionConfig = session.config,
            history = request.promptHistory ?: emptyList(),
            userInput = request.input,
            modelId = session.modelId,
            listener = listener,
            // P8 订阅：每步现读整个会话行——中途改模型/配置/工具下一步立刻生效
            sessionRefresher = { sessionRepo.getById(request.sessionId) },
        )
    }

    private suspend fun regenerate(request: TurnRequest.Regenerate, listener: AgentLoopListener) {
        if (request.replyId.isBlank() || request.assistantId.isBlank()) return
        val assistant = assistantRepo.getById(request.assistantId) ?: return
        val session = sessionRepo.getById(request.sessionId) ?: return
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
        runner().generate(
            assistant = assistant,
            // 会话 config 快照（#47：生成零引用；null = 哨兵，effectiveConfig 内回退一次）
            sessionConfig = session.config,
            sessionModelId = session.modelId,
            history = request.promptHistory,
            userInput = if (fromUser) target.parts else emptyList(),
            onFirstToken = { writer.markFirstToken(request.replyId) },
            onRoundAwaiting = { writer.markRoundAwaiting(request.replyId) },
            persist = { p, modelId, usage, lastUsage, stats, startedAt, finishedAt ->
                if (fromUser) {
                    writer.persistReply(request.replyId, request.sessionId, target.id, p, modelId, usage, lastUsage, stats, startedAt, finishedAt)
                } else {
                    writer.persistRegenerate(request.replyId, request.sessionId, target.id, p, modelId, usage, lastUsage, stats, startedAt, finishedAt)
                }
            },
            // P10-2：流式渲染走投影层（kernel.events → KernelEventProjection → writer），回调退役
            onDelta = { },
            listener = listener,
            // P8 全订阅：重生成轮同样每步现读会话行（与发送/程序化路径一致）
            sessionRefresher = { sessionRepo.getById(request.sessionId) },
        )
    }
}
