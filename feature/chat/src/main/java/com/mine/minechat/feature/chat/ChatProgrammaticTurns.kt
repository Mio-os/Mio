package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.TurnJob

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.RunRequest
import com.mine.minechat.core.kernel.RunSource
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * **程序化一轮**（T1.6）：定时 / 后台作业 / 子代理回报的统一入口。
 *
 * 与旧 `sendProgrammatic` 的差别（为什么要重写）：
 *  - 旧路径把唤醒塞进 UI 发送链路（读当前显示会话、清草稿、起乐观气泡），并**伪造**成用户点发送；
 *    非当前会话只能先落一条 user 行"排队"，永远不生成（陈旧 dangling）。
 *  - 本类只做一件事：`kernel.submit(source=SCHEDULE/JOB/SUBAGENT)`，由内核排队/串行/取消；
 *    目标会话**无论是否在屏**都真实跑一轮，结果落库。
 *  - 目标会话**正被显示**时仍走 live 叠加（注册在飞态 + 流式落屏），体验与用户发送一致；
 *    不在屏上时只写库，由下次打开时的 `reload` 自然出现。
 *
 * 落库口径：user 行是模型历史与消息树必需的锚，仍按 user 角色落（DSH 的 followup 同款——
 * 来源由 `RunSource` 与消息正文自述承载，不做隐式 prompt 注入）。
 */
internal class ChatProgrammaticTurns(
    private val kernel: AgentKernel<TurnJob>,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    private val sessions: ChatSessionManager,
    /** 宿主 UI 基底态：判「目标会话是否正被显示」= 是否走 live 叠加。 */
    private val uiState: MutableStateFlow<ChatUiState>,
    /** 在飞注册 + 落库收尾（`persistReply` 内含 reload / 通知 / 完成回调）。 */
    private val writer: ChatTimelineWriter,
    /** 宿主 lazy runner 的取值口（避免构造期拉起工具链）。 */
    private val runner: () -> ChatGenerationRunner,
    /** P5：收口后 goal 续跑检查（宿主注入；null = 不检查）。 */
    private val onGoalCheck: ((String) -> Unit)? = null,
) {

    /**
     * 投递一轮程序化生成；返回 false = 入参无效（空文本 / 空会话）未提交。
     *
     * 注意：true 只代表**内核已受理**（排队或开跑），不代表生成成功——终局语义与 UI 发送一致
     * （落库成功才算完成；失败只记日志，不弹 Snackbar：程序化轮没有"正在看"的页面）。
     */
    fun submit(sessionId: String, parts: List<ChatMessagePart>, source: RunSource): Boolean {
        if (sessionId.isBlank() || parts.isEmpty()) return false
        kernel.submit(
            RunRequest(
                sessionId = sessionId,
                input = TurnJob { listener -> runTurn(sessionId, parts, listener) },
                source = source,
            ),
        )
        return true
    }

    /**
     * P7：TurnRequest 的执行体（内核 turnExecutor 调这里——外部只传纯数据，不传闭包）。
     * 与 [submit] 的区别：不走 kernel.submit（由内核侧发起），本方法只做"解析→生成→落库"。
     */
    suspend fun executeTurn(request: com.mine.minechat.core.kernel.TurnRequest, listener: AgentLoopListener) {
        runTurn(request.sessionId, request.input, listener)
    }

    private suspend fun runTurn(
        sessionId: String,
        parts: List<ChatMessagePart>,
        listener: AgentLoopListener,
    ) {
        val session = sessionRepo.getById(sessionId) ?: return
        val assistant = assistantRepo.getById(session.assistantId) ?: return
        // 模型解析与 UI 路径对齐：不提前兜底 assistant，让 resolveModelId 的完整回退链自己处理
        // （session.modelId → UI 选中态 → assistant.modelId），保证两条路径用同一个模型（含思考配置）
        val modelId = session.modelId?.takeIf { it.isNotBlank() }
        if (modelId != null && modelRepo.getById(modelId) == null) return

        val history = messageRepo.getTimeline(sessionId).messages
        val config = session.config ?: SessionConfig.of(assistant)
        val userId = sessions.nextId()
        val replyId = sessions.nextId()
        // 目标会话正被显示 ⇒ 走 live 叠加（与用户发送同一条落屏路径）；否则纯后台落库
        val live = uiState.value.sessionId == sessionId
        var persisted = false
        if (live) writer.register(LiveGeneration(replyId = replyId, sessionId = sessionId, assistantId = assistant.id))
        try {
            messageRepo.appendUser(sessionId, userId, parts, history.lastOrNull()?.id)
            sessionRepo.touch(sessionId)
            withContext(AgentSessionContext(sessionId, replyId)) {
                runner().generate(
                    assistant = assistant,
                    sessionConfig = session.config,
                    history = history,
                    userInput = parts,
                    onFirstToken = { if (live) writer.markFirstToken(replyId) },
                    onRoundAwaiting = { if (live) writer.markRoundAwaiting(replyId) },
                    persist = { p, usedModelId, usage, lastUsage, stats, startedAt, finishedAt ->
                        if (!persisted) {
                            persisted = true
                            if (live) {
                                writer.persistReply(
                                    replyId, sessionId, userId, p, usedModelId, usage, lastUsage, stats,
                                    startedAt, finishedAt,
                                )
                            } else {
                                messageRepo.appendAssistant(
                                    sessionId = sessionId,
                                    id = replyId,
                                    parentId = userId,
                                    parts = p,
                                    modelId = usedModelId,
                                    usage = usage,
                                    lastUsage = lastUsage,
                                    stats = stats,
                                    createdAt = startedAt,
                                    finishedAt = finishedAt,
                                )
                                sessionRepo.touch(sessionId)
                            }
                        }
                    },
                    onDelta = { p -> if (live) writer.updateParts(replyId, p) },
                    listener = listener,
                    scope = GenerationScope(
                        sessionId = sessionId,
                        modelId = modelId,
                        localTools = config.localTools,
                        enabledMcpTools = config.enabledMcpTools,
                    ),
                    sessionModelId = modelId,
                )
            }
            // 不在屏时的落库结果：只刷新目标会话缓存（正显示时由 persistReply 的 reload 负责）
            if (!live) sessions.reload(sessionId)
            // 输出面（P4）：把终局 messageId 报给内核（外部调用方据此查 DB）
            listener.onResult(replyId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 程序化轮没有可回的页面：失败只留日志（子代理/定时器各自的终局语义在别处）
            MineLog.w(TAG, "[programmatic] $sessionId 生成失败：${e.message}")
        } finally {
            // 取消/失败时清掉可能残留的在飞态（成功路径已由 persistReply 摘除，幂等）
            if (live && !persisted) writer.remove(replyId)
        }
        // P5：收口后 goal 续跑检查（取消/失败也查——goal 可能还在，下轮继续）
        onGoalCheck?.invoke(sessionId)
    }

    private companion object {
        const val TAG = "MineChat"
    }
}
