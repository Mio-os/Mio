package com.mine.mio.core.flow.execution

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.orchestrate.ChatGenerationRunner
import com.mine.mio.core.agent.runtime.GenerationScope
import com.mine.mio.core.domain.automation.CompletedReplySource
import com.mine.mio.core.domain.repository.FlowExecutionRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.flow.FlowExecutionConfig
import com.mine.mio.core.flow.FlowInfoOutput
import com.mine.mio.core.model.*
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// 一次流程的节点适配器：父主链上下文持续保留，子执行只读其快照、不写父消息树。
internal class FlowNodeExecutor(
    private val runner: ChatGenerationRunner,
    private val executions: FlowExecutionRepository,
    private val messages: MessageRepository,
    private val sessions: SessionRepository,
    private val runId: String,
    private val identity: TurnIdentity,
    private val assistant: Assistant,
    private val config: SessionConfig,
    private val modelId: String?,
    private val userId: String,
    private val replyId: String,
    private val beforeMaterials: List<ChatMessagePart> = emptyList(),
    private val afterFinalReply: (suspend (List<ChatMessagePart>) -> List<ChatMessagePart>)? = null,
    private val retainContext: Boolean,
    private val replaceReplyId: String?,
    private val flowLive: FlowTaskLive,
    private val receiptMessages: List<PromptMessage>,
    private val initialAttachments: List<ChatMessagePart> = emptyList(),
    private val executionConfig: FlowExecutionConfig = FlowExecutionConfig(),
) {
    var finalReply: (suspend () -> Unit)? = null
        private set
    var finalParts: List<ChatMessagePart> = emptyList()
        private set

    private val mainHistory = mutableListOf<ChatMessage>()
    private val totals = FlowUsageTotals()
    private val flowStartedAt = System.currentTimeMillis()
    private var mainStageCount = 0

    // 分支查询历史策略不同，但主链已经发生的输入/正文/工具块始终保留。
    private fun context(history: List<ChatMessage>) = history + mainHistory.toList()

    fun reportUsage(listener: AgentLoopListener) {
        totals.snapshot().let { (usage, stats) -> listener.onLiveStats(usage, stats) }
    }

    suspend fun info(task: FlowInfoTask, history: List<ChatMessage>, input: String, id: String): FlowInfoOutput {
        var result = FlowInfoOutput("")
        runner.generate(
            identity = identity.copy(replyId = id, toolScopeId = id, flowTaskId = id), assistant = assistant,
            sessionConfig = AgentConfigResolver.forFlowNode(config, task.presetId),
            history = context(history), userInput = listOf(ChatMessagePart.Text(input)) + if (mainStageCount == 0) initialAttachments else emptyList(),
            flowBeforeMaterials = beforeMaterials,
            onFirstToken = {}, onRoundAwaiting = {}, onDelta = {},
            persist = { parts, _, usage, _, stats, _, _ ->
                totals.put(id, usage, stats)
                result = FlowInfoOutput(textOf(parts), inputTokens = usage?.promptTokens ?: 0,
                    outputTokens = usage?.completionTokens ?: 0, parts = parts)
            },
            // 独立 listener 和 inbox：子回合不能关闭父 run，也不能抢走插话。
            receiptMessages = receiptMessages,
            listener = flowLive.listener(id), scope = GenerationScope(sessionId = identity.sessionId),
            sessionModelId = modelId, isolatedInbox = true, toolsEnabled = task.toolsEnabled,
            maxSteps = executionConfig.infoTaskMaxSteps, recordingSessionId = id.replace('/', '_'),
        )
        return result
    }

    suspend fun main(
        node: FlowNode, history: List<ChatMessage>, input: String?, isFinal: Boolean,
        routeHint: String?, listener: AgentLoopListener, infoResults: List<FlowTaskExecution>,
    ): String {
        val id = "$runId/${node.id}/main"
        val attachments = if (mainStageCount++ == 0) initialAttachments else emptyList()
        val inputText = input?.takeIf { it.isNotBlank() } ?: if (attachments.isNotEmpty()) "" else "（上游无输出）"
        val prompt = flowMainPrompt(id, context(history), inputText, infoResults, attachments)
        var row = FlowTaskExecution(id, node.id, node.name, inputText)
        var captured = emptyList<ChatMessagePart>()
        executions.task(runId, row)
        try {
            runner.generate(
                identity = identity.copy(replyId = if (isFinal) replyId else id, flowTaskId = id), assistant = assistant,
                sessionConfig = AgentConfigResolver.forFlowNode(config, node.presetId),
                systemPromptOverride = routeHint.orEmpty(), history = prompt.history,
                userInput = prompt.userInput, flowBeforeMaterials = beforeMaterials,
                receiptMessages = receiptMessages,
                onFirstToken = {}, onRoundAwaiting = {}, onDelta = {},
                persist = { parts, mid, usage, lastUsage, stats, _, finishedAt ->
                    totals.put(id, usage, stats)
                    captured = parts
                    row = row.copy(output = flowOutput(parts),
                        inputTokens = usage?.promptTokens ?: 0, outputTokens = usage?.completionTokens ?: 0, parts = parts)
                    if (isFinal) {
                        finalParts = parts
                        val (totalUsage, combined) = totals.snapshot()
                        val totalStats = combined.copy(interrupted = stats?.interrupted == true)
                        val write = suspend {
                            if (replaceReplyId == null) {
                                messages.appendAssistant(identity.sessionId, replyId, userId, parts, mid,
                                    totalUsage, lastUsage, totalStats, flowStartedAt, finishedAt)
                            } else {
                                messages.regenerate(replaceReplyId, replyId, parts, mid,
                                    totalUsage, lastUsage, totalStats, flowStartedAt, finishedAt)
                            }
                            sessions.touch(identity.sessionId)
                        }
                        if (coroutineContext[CompletedReplySource] != null) finalReply = write
                        else if (replaceReplyId == null) write()
                    }
                },
                listener = flowLive.listener(id, FlowMainListener(listener, isFinal, id, totals)),
                scope = GenerationScope(sessionId = identity.sessionId), sessionModelId = modelId,
                flowAfterTurn = afterFinalReply.takeIf { isFinal },
                isolatedInbox = true, recordingSessionId = id.replace('/', '_'),
            )
            if (isFinal) check(captured.isNotEmpty()) { "流程终点未返回可保存的回复" }
            row = row.copy(status = FlowExecutionStatus.SUCCEEDED)
            executions.task(runId, row)
            if (retainContext) {
                mainHistory += prompt.addedHistory
                mainHistory += ChatMessage("$id/output", ChatRole.Assistant, captured)
            }
            return row.output
        } catch (e: CancellationException) {
            withContext(NonCancellable) { executions.task(runId, row.copy(status = FlowExecutionStatus.CANCELLED)) }
            throw e
        } catch (e: Exception) {
            executions.task(runId, row.copy(status = FlowExecutionStatus.FAILED, error = e.message))
            throw e
        }
    }
}

// 主节点只能上报进度；完成/取消/失败的顶层括号由整个流程统一发送一次。
internal class FlowMainListener(
    private val parent: AgentLoopListener, private val visible: Boolean,
    private val id: String, private val totals: FlowUsageTotals,
) : AgentLoopListener {
    override fun onStepStart(turn: Int, step: Int) = parent.onStepStart(turn, step)
    override fun onStepEnd(turn: Int, step: Int) = parent.onStepEnd(turn, step)
    override fun onTools(turn: Int, step: Int, count: Int) = parent.onTools(turn, step, count)
    override fun onRetry(attempt: Int, maxAttempts: Int, reason: String, delayMs: Long) =
        parent.onRetry(attempt, maxAttempts, reason, delayMs)
    override fun onFirstToken() = parent.onFirstToken()
    override fun onRoundAwaiting() = parent.onRoundAwaiting()
    override fun onPartsSnapshot(parts: List<ChatMessagePart>) { if (visible) parent.onPartsSnapshot(parts) }
    override fun onTextDelta(text: String) { if (visible) parent.onTextDelta(text) }
    override fun onOutputReady(text: String, artifacts: List<RunOutputArtifact>) {
        if (visible) parent.onOutputReady(text, artifacts)
    }
    override fun onThinkingDelta(text: String) { if (visible) parent.onThinkingDelta(text) }
    override fun onToolCallStart(name: String, arguments: String) { if (visible) parent.onToolCallStart(name, arguments) }
    override fun onToolCallResult(name: String, isError: Boolean, result: String) {
        if (visible) parent.onToolCallResult(name, isError, result)
    }
    override fun onLiveStats(usage: TokenUsage, stats: GenerationStats) {
        totals.put(id, usage, stats)
        if (visible) totals.snapshot().let { (u, s) -> parent.onLiveStats(u, s) }
    }
}

private fun textOf(parts: List<ChatMessagePart>) = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }

internal fun flowOutput(parts: List<ChatMessagePart>): String {
    val text = textOf(parts)
    val receipts = parts.filterIsInstance<ChatMessagePart.Tool>()
        .filter { it.name in setOf("generate_video", "get_video_task", "generate_image_advanced", "get_image_task") && !it.running }
        .mapNotNull { part -> com.mine.mio.core.domain.generation.videoReceiptId(part.content)
            ?.takeUnless(text::contains)?.let { part.content } }
    return (listOf(text).filter(String::isNotEmpty) + receipts.distinct()).joinToString("\n")
}
