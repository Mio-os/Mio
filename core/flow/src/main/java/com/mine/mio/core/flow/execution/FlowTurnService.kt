package com.mine.mio.core.flow.execution

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentStatus
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.orchestrate.ChatGenerationRunner
import com.mine.mio.core.agent.orchestrate.activityReporter
import com.mine.mio.core.agent.orchestrate.generationErrorText
import com.mine.mio.core.agent.orchestrate.hookAuditSink
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.SessionContextDiff
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionResolution
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.flow.FlowCollabRunner
import com.mine.mio.core.flow.FlowEngine
import com.mine.mio.core.flow.FlowHistorySource
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.FlowExecutionStatus
import com.mine.mio.core.model.FlowHistory
import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.log.MineLog
import java.util.UUID
import kotlinx.coroutines.CancellationException

// 流程模式执行服务：FLOW run 的完整执行体，通过 TurnPipelineRegistry 接入轮次级与流程级可插拔钩子。
class FlowTurnService(
    private val runner: () -> ChatGenerationRunner,
    private val sessionRepo: SessionRepository,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    private val flowRepo: FlowRepository,
    private val executions: com.mine.mio.core.domain.repository.FlowExecutionRepository,
    private val flowLive: FlowTaskLive,
    private val onCompletedReply: (String, String, List<ChatMessagePart>, com.mine.mio.core.model.RunSource?, com.mine.mio.core.model.RunContext) -> Unit = { _, _, _, _, _ -> },
    private val onTimelineChanged: suspend (String) -> Unit = {},
    private val recorder: com.mine.mio.core.session.SessionRecorder =
        com.mine.mio.core.session.SessionRecorder.Noop,
    private val pipelineRegistry: TurnPipelineRegistry? = null,
) : com.mine.mio.core.agent.orchestrate.FlowTurnPort {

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
        val replyId = request.replyId ?: UUID.randomUUID().toString()
        listener.onReplyAnchor(replyId)
        if (persistedUserId == null && receipts == null) {
            val history = messageRepo.getTimeline(sessionId).messages
            messageRepo.appendUser(sessionId, userId, request.input, history.lastOrNull { it.id != userId }?.id, request.source.name.lowercase())
            sessionRepo.touch(sessionId)
            onTimelineChanged(sessionId)
        }

        val runId = listener.executionId ?: replyId
        val generation = runner()
        val activeRegistry = pipelineRegistry ?: generation.pipelineRegistry
        val hookAudit = recorder.hookAuditSink(sessionId)
        val turnPipeline = activeRegistry.turnPipeline(
            sessionId = sessionId,
            assistantId = assistant.id,
            runId = runId,
            onRecord = hookAudit,
        )
        val turnContext = TurnLifecycleContext(
            runId = runId,
            sessionId = sessionId,
            replyId = replyId,
            identity = identity.copy(replyId = replyId, userMessageId = userId),
            assistant = assistant,
            config = config,
            runMode = RunMode.FLOW,
            input = request.input,
            modelId = modelId ?: config.chatModelId,
            isMainSession = resolution.session.sessionType == SessionType.MAIN,
            history = { request.promptHistory ?: messageRepo.getTimeline(sessionId).messages },
            reportActivity = listener.activityReporter(),
        )
        executions.begin(
            com.mine.mio.core.model.FlowExecution(
                runId, sessionId, replyId, graph, text, System.currentTimeMillis(),
                userMessageId = userId, replacedReplyId = replay?.replaceReplyId,
            ),
        )
        listener.onTurnStart(1)
        var executor: FlowNodeExecutor? = null
        try {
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
            val before = turnPipeline.runBeforeTurn(turnContext)
            val initialReminders = buildList {
                val startup = activeRegistry.consumePendingSessionContexts(sessionId)
                SessionContextDiff().project(startup, SessionLifecycleSource.STARTUP)?.let(::add)
                if (request.resumed) {
                    val resumeContexts = activeRegistry.sessionPipeline(sessionId, assistant.id, hookAudit).run(
                        SessionLifecycleInput(sessionId, assistant.id.orEmpty(), SessionLifecycleSource.RESUME),
                    )
                    SessionContextDiff().project(resumeContexts, SessionLifecycleSource.RESUME)?.let(::add)
                }
                addAll(request.sessionReminders)
            }
            var directText = ""
            var completedParts: List<ChatMessagePart> = emptyList()
            val write = if (before.shortCircuitReply == null) {
                val nodeExecutor = FlowNodeExecutor(
                    generation, executions, messageRepo, sessionRepo,
                    runId, identity, assistant, config, modelId, receipts?.parentId ?: userId, replyId,
                    beforeMaterials = before.materials,
                    afterFinalReply = { candidate ->
                        turnPipeline.runAfterTurn(turnContext, candidate, before.materials, before.attachments)
                    },
                    retainContext = graph.nodes.any { it.parallelTasks.isNotEmpty() },
                    replaceReplyId = replay?.replaceReplyId, flowLive = flowLive,
                    receiptMessages = initialReminders + receipts?.messages.orEmpty(),
                    initialAttachments = request.input.filterNot { it is ChatMessagePart.Text },
                )
                executor = nodeExecutor
                val engine = FlowEngine(
                    collab = FlowCollabRunner { node, nodeHistory, input, isFinal, routeHint, l, results ->
                        nodeExecutor.main(node, nodeHistory, input, isFinal, routeHint, l, results).also { out ->
                            if (out.isNotBlank()) {
                                logNode(
                                    sessionId,
                                    runId,
                                    replyId,
                                    com.mine.mio.core.model.session.SessionEventTypes.NODE_OUTPUT,
                                    node.name,
                                    out.take(4_000),
                                )
                            }
                        }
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
                    parallelInfo = com.mine.mio.core.flow.ParallelInfoStage(
                        runId, executions, com.mine.mio.core.flow.FlowInfoRunner(nodeExecutor::info), flowLive::settledParts,
                    ),
                    onProgress = { executions.node(runId, it) },
                    lifecycle = activeRegistry.flowPipeline(sessionId = sessionId, runId = runId, onRecord = hookAudit),
                    runId = runId,
                )
                val finalOutput = engine.execute(graph, sessionId, text.ifBlank { null }, audited)
                nodeExecutor.finalReply?.also { completedParts = nodeExecutor.finalParts } ?: run {
                    val finalParts = turnPipeline.runAfterTurn(
                        turnContext,
                        listOf(ChatMessagePart.Text(finalOutput)).filter { it.content.isNotBlank() },
                        before.materials,
                        before.attachments,
                    )
                    check(finalParts.isNotEmpty()) { "流程终点未返回可保存的回复" }
                    completedParts = finalParts
                    directText = finalParts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }
                    val previous = replay?.replaceReplyId
                    listener.onPartsSnapshot(finalParts)
                    suspend {
                        if (previous == null) messageRepo.appendAssistant(
                            sessionId, replyId, userId, finalParts, null, null, null, null, finishedAt = System.currentTimeMillis(),
                        ) else messageRepo.regenerate(
                            previous, replyId, finalParts, null, null, null, null, finishedAt = System.currentTimeMillis(),
                        )
                        sessionRepo.touch(sessionId)
                    }
                }
            } else {
                val final = turnPipeline.runAfterTurn(turnContext, before.shortCircuitReply!!, before.materials, before.attachments)
                completedParts = final
                directText = final.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }
                val previous = replay?.replaceReplyId
                listener.onPartsSnapshot(final)
                suspend {
                    if (previous == null) messageRepo.appendAssistant(
                        sessionId, replyId, userId, final, null, null, null, null, finishedAt = System.currentTimeMillis(),
                    ) else messageRepo.regenerate(
                        previous, replyId, final, null, null, null, null, finishedAt = System.currentTimeMillis(),
                    )
                    sessionRepo.touch(sessionId)
                }
            }
            listener.stageFinalReply(replyId, write)
            executor?.reportUsage(listener)
            listener.afterTerminal { status ->
                val executionStatus = when (status) {
                    AgentStatus.COMPLETED -> FlowExecutionStatus.SUCCEEDED
                    AgentStatus.ABORTED -> FlowExecutionStatus.CANCELLED
                    AgentStatus.FAILED -> FlowExecutionStatus.FAILED
                }
                executions.finish(runId, executionStatus)
                onTimelineChanged(sessionId)
                if (status == AgentStatus.COMPLETED) {
                    if (directText.isNotBlank()) listener.onOutputReady(text = directText)
                    listener.onCompleted(com.mine.mio.core.agent.AgentRunResult(status, 0))
                    onCompletedReply(sessionId, replyId, completedParts, identity.runSource, identity.context)
                }
            }
        } catch (e: CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                executions.finish(runId, FlowExecutionStatus.CANCELLED)
                turnPipeline.runTurnError(com.mine.mio.core.domain.lifecycle.TurnErrorContext(turnContext, e, aborted = true))
            }
            listener.onTurnAborted()
            throw e
        } catch (e: Throwable) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                executions.finish(runId, FlowExecutionStatus.FAILED, e.message)
                turnPipeline.runTurnError(com.mine.mio.core.domain.lifecycle.TurnErrorContext(turnContext, e, aborted = false))
            }
            executor?.reportUsage(listener)
            MineLog.w(TAG, "[flow] $sessionId 流程执行失败", e)
            listener.onTurnFailed(generationErrorText(e))
        } finally {
            flowLive.clear(runId)
            activeRegistry.clearScope(HookScope.Run(runId))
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
