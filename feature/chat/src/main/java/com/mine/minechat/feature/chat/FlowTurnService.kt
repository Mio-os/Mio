package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.flow.FlowCollabRunner
import com.mine.minechat.core.flow.FlowEngine
import com.mine.minechat.core.flow.FlowHistorySource
import com.mine.minechat.core.kernel.TurnRequest
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.FlowHistory
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

/**
 * 流程模式执行服务（#65 M1）：FLOW run 的完整执行体——resolve 会话/助手/图 →
 * **用户输入 run 开始即落库**（D13：历史通道天然携带用户问题）→ [FlowEngine] 按链跑节点协作 →
 * 终节点收口落库一条 assistant（本轮树内 = user 行 + 终局一条；中间产出不进树，D11/D13）。
 *
 * 节点协作 = **伪 assistant**（`systemPrompt` = 节点提示词，SIMPLE 语义 D4）复用
 * [ChatGenerationRunner] 全套管线（多步工具循环 / 审批四闸 / 流式 / 梯度重试）——
 * 工具由模型在协作内自主调用（会话勾组门控，D13）；中间节点 persist no-op、终节点 appendAssistant。
 * 历史按节点策略取会话树（NONE / RECENT(k)=链尾 2k 条 / FULL）；
 * 节点协作**冻结配置**（sessionRefresher = null；会话行热切换对流程节点 = M2 再议）。
 */
internal class FlowTurnService(
    private val runner: () -> ChatGenerationRunner,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    private val flowRepo: FlowRepository,
    private val sessions: ChatSessionManager,
) {

    suspend fun execute(request: TurnRequest, listener: AgentLoopListener) {
        val sessionId = request.sessionId
        val session = sessionRepo.getById(sessionId)
            ?: return listener.onTurnFailed("会话不存在：$sessionId")
        val assistant = assistantRepo.getById(session.assistantId)
            ?: return listener.onTurnFailed("助手不存在：${session.assistantId}")
        val config = session.config ?: SessionConfig.of(assistant)
        if (config.flowId.isBlank()) {
            return listener.onTurnFailed("流程模式未绑定流程图——请在配置区「执行模式」里选择一张图")
        }
        val graph = flowRepo.getById(config.flowId)
            ?: return listener.onTurnFailed("流程图已被删除或不可读（${config.flowId}）")
        val modelId = session.modelId?.takeIf { it.isNotBlank() }
        if (modelId != null && modelRepo.getById(modelId) == null) {
            return listener.onTurnFailed("未找到模型「$modelId」，可能已被删除。")
        }

        val text = request.input.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val history = messageRepo.getTimeline(sessionId).messages
        val userId = sessions.nextId()
        val replyId = sessions.nextId()
        messageRepo.appendUser(sessionId, userId, request.input, history.lastOrNull()?.id)
        sessionRepo.touch(sessionId)
        sessions.reload(sessionId)

        val engine = FlowEngine(
            collab = FlowCollabRunner { node, nodeHistory, input, isFinal, l ->
                runCollab(sessionId, userId, replyId, assistant, config, modelId, node, nodeHistory, input, isFinal, l)
            },
            historySource = FlowHistorySource { sid, strategy, k ->
                when (strategy) {
                    FlowHistory.NONE -> emptyList()
                    FlowHistory.FULL -> messageRepo.getTimeline(sid).messages
                    FlowHistory.RECENT -> messageRepo.getTimeline(sid).messages.takeLast(k.coerceAtLeast(1) * 2)
                }
            },
        )
        try {
            engine.execute(graph, sessionId, text.ifBlank { null }, listener)
            sessions.reload(sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            MineLog.w(TAG, "[flow] $sessionId 流程执行失败：${e.message}")
            listener.onTurnFailed(generationErrorText(e))
        }
    }

    /** 一场节点协作：伪 assistant + 引擎给的历史/输入 → 收口产出文本（登记簿由引擎登记）。 */
    private suspend fun runCollab(
        sessionId: String,
        userId: String,
        replyId: String,
        assistant: Assistant,
        config: SessionConfig,
        modelId: String?,
        node: FlowNode,
        history: List<ChatMessage>,
        input: String?,
        isFinal: Boolean,
        listener: AgentLoopListener,
    ): String {
        val captured = mutableListOf<ChatMessagePart>()
        runner().generate(
            assistant = assistant.copy(systemPrompt = node.prompt),
            sessionConfig = config,
            history = history,
            userInput = listOf(ChatMessagePart.Text(input?.takeIf { it.isNotBlank() } ?: "（上游无输出）")),
            onFirstToken = {},
            onRoundAwaiting = {},
            persist = { parts, mid, usage, lastUsage, stats, startedAt, finishedAt ->
                captured.clear()
                captured += parts
                if (isFinal) {
                    messageRepo.appendAssistant(
                        sessionId = sessionId,
                        id = replyId,
                        parentId = userId,
                        parts = parts,
                        modelId = mid,
                        usage = usage,
                        lastUsage = lastUsage,
                        stats = stats,
                        createdAt = startedAt,
                        finishedAt = finishedAt,
                    )
                    sessionRepo.touch(sessionId)
                }
            },
            onDelta = {},
            listener = listener,
            scope = GenerationScope(sessionId = sessionId),
            sessionModelId = modelId,
        )
        return captured.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
    }

    private companion object {
        const val TAG = "MineChat"
    }
}
