package com.mine.mio.core.flow.execution

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentStatus
import com.mine.mio.core.model.FlowExecutionStatus
import com.mine.mio.core.agent.orchestrate.ChatGenerationRunner
import com.mine.mio.core.agent.orchestrate.generationErrorText
import java.util.UUID
import com.mine.mio.core.agent.runtime.GenerationScope
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.flow.FlowCollabRunner
import com.mine.mio.core.flow.FlowEngine
import com.mine.mio.core.flow.FlowHistorySource
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.session.SessionResolution
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.FlowHistory
import com.mine.mio.core.model.FlowNode
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

// 流程模式执行服务：FLOW run 的完整执行体——resolve 会话/助手/图 → 用户输入 run 开始即落库 →
// FlowEngine 按链跑节点协作（伪 assistant 复用 ChatGenerationRunner 全套管线），终节点收口落库一条 assistant；中间产出不进树。
class FlowTurnService(
    private val runner: () -> ChatGenerationRunner,
    private val sessionRepo: SessionRepository,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    private val flowRepo: FlowRepository,
    private val executions: com.mine.mio.core.domain.repository.FlowExecutionRepository,
    private val flowLive: FlowTaskLive,
    private val onCompletedReply: (String, String, com.mine.mio.core.model.RunSource?, com.mine.mio.core.model.RunContext) -> Unit = { _, _, _, _ -> },
    // 会话节点边界日志；正文与子执行结果存入流程运行库。
    private val onTimelineChanged: suspend (String) -> Unit = {},
    private val recorder: com.mine.mio.core.session.SessionRecorder =
        com.mine.mio.core.session.SessionRecorder.Noop,
) : com.mine.mio.core.agent.orchestrate.FlowTurnPort {

    // FLOW run 执行体：UI 主路径带 persistedUserId（用户行已落库，直接当终局父锚）；
    // 程序化/外部不带——本服务自己落用户行。
    override suspend fun execute(
        request: TurnRequest.Send, listener: AgentLoopListener, identity: TurnIdentity,
        resolution: SessionResolution.Resolved,
        replay: com.mine.mio.core.agent.orchestrate.FlowReplay?,
        receipts: com.mine.mio.core.agent.orchestrate.ReceiptDelivery?,
    ) {
        val persistedUserId = request.persistedUserId ?: receipts?.userMessageId
        val sessionId = request.sessionId
        val assistant = resolution.assistant
        val config = resolution.config
        if (config.flowId.isBlank()) {
            return listener.onTurnFailed("流程模式未绑定流程图，请在「绑定 → Agent」选择。")
        }
        val graph = flowRepo.getById(config.flowId)
            ?: return listener.onTurnFailed("流程图已被删除或不可读（${config.flowId}）")
        val modelId = config.chatModelId.takeIf { it.isNotBlank() }
        if (modelId != null && modelRepo.getById(modelId) == null) {
            return listener.onTurnFailed("未找到模型「$modelId」，可能已被删除。")
        }

        val text = request.input.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val userId = persistedUserId ?: receipts?.parentId ?: request.inboxUserId ?: UUID.randomUUID().toString()
        // 终局行 id：UI 主路径优先用气泡 id（请求带来）——reload 后 withLive 按 id 原位无缝换成 DB 行
        val replyId = request.replyId ?: UUID.randomUUID().toString()
        listener.onReplyAnchor(replyId)
        if (persistedUserId == null && receipts == null) {
            // 用户输入 run 开始即落库（历史通道天然携带用户问题）；source = 唤醒源（UI 主路径恒 user，程序化轮如实落 kind）
            val history = messageRepo.getTimeline(sessionId).messages
            val triggerRunId = (listener.executionId ?: replyId).takeIf { request.source != com.mine.mio.core.model.RunSource.USER }
            messageRepo.appendUser(sessionId, userId, request.input, history.lastOrNull { it.id != userId }?.id, request.source.name.lowercase(), runId = triggerRunId)
            sessionRepo.touch(sessionId)
            onTimelineChanged(sessionId)
        }

        val runId = listener.executionId ?: replyId
        val generation = runner()
        val active = generation.intervention(identity.copy(replyId = replyId, userMessageId = userId), assistant, config, request.input) {
            request.promptHistory ?: messageRepo.getTimeline(sessionId).messages
        }
        val executor = FlowNodeExecutor(generation, executions, messageRepo, sessionRepo,
            runId, identity, assistant, config, modelId, receipts?.parentId ?: userId, replyId,
            intervention = active, retainContext = graph.nodes.any { it.parallelTasks.isNotEmpty() },
            replaceReplyId = replay?.replaceReplyId, flowLive = flowLive, receiptMessages = receipts?.messages.orEmpty(),
            initialAttachments = request.input.filterNot { it is ChatMessagePart.Text })
        val engine = FlowEngine(
            collab = FlowCollabRunner { node, nodeHistory, input, isFinal, routeHint, l, results ->
                executor.main(node, nodeHistory, input, isFinal, routeHint, l, results)
            },
            historySource = FlowHistorySource { sid, strategy, k ->
                if (strategy == FlowHistory.NONE) {
                    emptyList()
                } else {
                    val history = if (replay != null) request.promptHistory.orEmpty()
                    else messageRepo.getTimeline(sid).messages.filterNot { it.id == userId || it.id in receipts?.rowIds.orEmpty() }
                    if (strategy == FlowHistory.FULL) history else history.takeLast(k.coerceAtLeast(1) * 2)
                }
            },
            parallelInfo = com.mine.mio.core.flow.ParallelInfoStage(runId, executions,
                com.mine.mio.core.flow.FlowInfoRunner(executor::info), flowLive::settledParts),
            onProgress = { executions.node(runId, it) },
        )
        executions.begin(com.mine.mio.core.model.FlowExecution(runId, sessionId, replyId,
            graph, text, System.currentTimeMillis(), userMessageId = userId, replacedReplyId = replay?.replaceReplyId))
        listener.onTurnStart(1)
        try {
            // 节点边界双写：内核投影与会话日志。
            val audited = object : AgentLoopListener by listener {
                override fun onNodeStarted(name: String) {
                    listener.onNodeStarted(name)
                    logNode(sessionId, runId, replyId, com.mine.mio.core.model.session.SessionEventTypes.NODE_START, name, null)
                }

                override fun onNodeEnded(name: String) {
                    listener.onNodeEnded(name)
                    logNode(sessionId, runId, replyId, com.mine.mio.core.model.session.SessionEventTypes.NODE_END, name, null)
                }
            }
            val direct = active?.begin()
            var directText = ""
            val write = if (direct == null) {
                engine.execute(graph, sessionId, text.ifBlank { null }, audited)
                checkNotNull(executor.finalReply) { "流程终点未返回可保存的回复" }
            } else {
                val final = active.finish(direct)
                directText = final.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }
                val previous = replay?.replaceReplyId
                listener.onPartsSnapshot(final)
                suspend {
                    if (previous == null) messageRepo.appendAssistant(sessionId, replyId, userId, final, null,
                        null, null, null, finishedAt = System.currentTimeMillis(), runId = runId)
                    else messageRepo.regenerate(previous, replyId, final, null, null, null, null,
                        finishedAt = System.currentTimeMillis(), runId = runId)
                    sessionRepo.touch(sessionId)
                }
            }
            listener.stageFinalReply(replyId, write)
            executor.reportUsage(listener)
            listener.afterTerminal { status ->
                val executionStatus = when (status) {
                    AgentStatus.COMPLETED -> FlowExecutionStatus.SUCCEEDED
                    AgentStatus.ABORTED -> FlowExecutionStatus.CANCELLED
                    AgentStatus.FAILED -> FlowExecutionStatus.FAILED
                }
                executions.finish(runId, executionStatus)
                onTimelineChanged(sessionId)
                if (status == AgentStatus.COMPLETED) {
                    if (directText.isNotBlank()) listener.onOutputReady(directText)
                    listener.onCompleted(com.mine.mio.core.agent.AgentRunResult(status, 0))
                    onCompletedReply(sessionId, replyId, identity.runSource, identity.context)
                }
            }
        } catch (e: CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                executions.finish(runId, com.mine.mio.core.model.FlowExecutionStatus.CANCELLED)
            }
            listener.onTurnAborted()
            throw e
        } catch (e: Throwable) {
            executions.finish(runId, com.mine.mio.core.model.FlowExecutionStatus.FAILED, e.message)
            executor.reportUsage(listener)
            MineLog.w(TAG, "[flow] $sessionId 流程执行失败", e)
            listener.onTurnFailed(generationErrorText(e))
        } finally {
            flowLive.clear(runId)
        }
    }

    private fun logNode(sessionId: String, runId: String, replyId: String, type: String, name: String, output: String?) {
        recorder.custom(
            sessionId,
            type,
            kotlinx.serialization.json.buildJsonObject {
                put("runId", kotlinx.serialization.json.JsonPrimitive(runId))
                put("replyId", kotlinx.serialization.json.JsonPrimitive(replyId))
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
                if (output != null) put("output", kotlinx.serialization.json.JsonPrimitive(output))
            },
        )
    }

    private companion object {
        const val TAG = "Mio"
    }
}
