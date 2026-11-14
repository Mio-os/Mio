package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.orchestrate.ChatGenerationRunner
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.flow.FlowCollabRunner
import com.mine.minechat.core.flow.FlowEngine
import com.mine.minechat.core.flow.FlowHistorySource
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.FlowHistory
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

// 流程模式执行服务：FLOW run 的完整执行体——resolve 会话/助手/图 → 用户输入 run 开始即落库 →
// FlowEngine 按链跑节点协作（伪 assistant 复用 ChatGenerationRunner 全套管线），终节点收口落库一条 assistant；中间产出不进树。
// T9.3：实现 core:agent/orchestrate/FlowTurnPort（只接口化不搬家——FlowEngine/会话缓存/审计接线是宿主装配面）。
internal class FlowTurnService(
    private val runner: () -> ChatGenerationRunner,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    private val flowRepo: FlowRepository,
    private val sessions: ChatSessionManager,
    private val executions: com.mine.minechat.core.domain.repository.FlowExecutionRepository,
    // 会话节点边界日志；正文与子执行结果存入流程运行库。
    private val recorder: com.mine.minechat.core.session.SessionRecorder =
        com.mine.minechat.core.session.SessionRecorder.Noop,
) : com.mine.minechat.core.agent.orchestrate.FlowTurnPort {

    // FLOW run 执行体：UI 主路径带 persistedUserId（用户行已落库，直接当终局父锚）；
    // 程序化/外部不带——本服务自己落用户行。
    override suspend fun execute(request: TurnRequest.Send, listener: AgentLoopListener, identity: TurnIdentity) {
        val persistedUserId = request.persistedUserId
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
        val userId = persistedUserId ?: sessions.nextId()
        // 终局行 id：UI 主路径优先用气泡 id（请求带来）——reload 后 withLive 按 id 原位无缝换成 DB 行
        val replyId = request.replyId ?: sessions.nextId()
        if (persistedUserId == null) {
            // 用户输入 run 开始即落库（历史通道天然携带用户问题）；source = 唤醒源（UI 主路径恒 user，程序化轮如实落 kind）
            val history = messageRepo.getTimeline(sessionId).messages
            messageRepo.appendUser(sessionId, userId, request.input, history.lastOrNull()?.id, request.source.name.lowercase())
            sessionRepo.touch(sessionId)
            sessions.reload(sessionId)
        }

        val runId = listener.executionId ?: replyId
        val executor = FlowNodeExecutor(runner(), executions, messageRepo, sessionRepo,
            runId, identity, assistant, config, modelId, userId, replyId,
            retainContext = graph.nodes.any { it.parallelTasks.isNotEmpty() })
        val engine = FlowEngine(
            collab = FlowCollabRunner { node, nodeHistory, input, isFinal, routeHint, l, results ->
                executor.main(node, nodeHistory, input, isFinal, routeHint, l, results)
            },
            historySource = FlowHistorySource { sid, strategy, k ->
                when (strategy) {
                    FlowHistory.NONE -> emptyList()
                    FlowHistory.FULL -> messageRepo.getTimeline(sid).messages.filterNot { it.id == userId }
                    FlowHistory.RECENT -> messageRepo.getTimeline(sid).messages.filterNot { it.id == userId }.takeLast(k.coerceAtLeast(1) * 2)
                }
            },
            parallelInfo = com.mine.minechat.core.flow.ParallelInfoStage(runId, executions,
                com.mine.minechat.core.flow.FlowInfoRunner(executor::info)),
        )
        executions.begin(com.mine.minechat.core.model.FlowExecution(runId, sessionId, replyId,
            graph, text, System.currentTimeMillis()))
        listener.onTurnStart(1)
        try {
            // 节点边界双写：内核投影与会话日志。
            val audited = object : AgentLoopListener by listener {
                override fun onNodeStarted(name: String) {
                    listener.onNodeStarted(name)
                    logNode(sessionId, com.mine.minechat.core.model.session.SessionEventTypes.NODE_START, name, null)
                }

                override fun onNodeEnded(name: String) {
                    listener.onNodeEnded(name)
                    logNode(sessionId, com.mine.minechat.core.model.session.SessionEventTypes.NODE_END, name, null)
                }
            }
            engine.execute(graph, sessionId, text.ifBlank { null }, audited)
            executions.finish(runId, com.mine.minechat.core.model.FlowExecutionStatus.SUCCEEDED)
            sessions.reload(sessionId)
            listener.onResult(replyId)
            executor.reportUsage(listener)
            listener.onCompleted(com.mine.minechat.core.agent.AgentRunResult(com.mine.minechat.core.agent.AgentStatus.COMPLETED, 0))
        } catch (e: CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                executions.finish(runId, com.mine.minechat.core.model.FlowExecutionStatus.CANCELLED)
            }
            listener.onTurnAborted()
            throw e
        } catch (e: Throwable) {
            executions.finish(runId, com.mine.minechat.core.model.FlowExecutionStatus.FAILED, e.message)
            executor.reportUsage(listener)
            MineLog.w(TAG, "[flow] $sessionId 流程执行失败：${e.message}")
            listener.onTurnFailed(generationErrorText(e))
        }
    }

    private fun logNode(sessionId: String, type: String, name: String, output: String?) {
        recorder.custom(
            sessionId,
            type,
            kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
                if (output != null) put("output", kotlinx.serialization.json.JsonPrimitive(output))
            },
        )
    }

    private companion object {
        const val TAG = "MineChat"
    }
}

// ChatSendCoordinator 专用装配：缺的仓（model/message/flow/recorder）经 GlobalContext 取——守 coordinator 300 硬门。
internal fun FlowTurnService(
    runner: () -> ChatGenerationRunner,
    sessionRepo: SessionRepository,
    assistantRepo: AssistantRepository,
    sessions: ChatSessionManager,
): FlowTurnService {
    val koin = org.koin.core.context.GlobalContext.get()
    return FlowTurnService(
        runner, sessionRepo, assistantRepo,
        koin.get(), koin.get(), koin.get(), sessions, koin.get(),
        recorder = koin.get(),
    )
}
