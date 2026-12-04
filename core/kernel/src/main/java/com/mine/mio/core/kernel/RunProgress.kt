package com.mine.mio.core.kernel

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentRunResult
import com.mine.mio.core.agent.AgentStatus
import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.session.AgentOutputKind
import com.mine.mio.core.domain.session.SessionTurnResult
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.model.session.TurnEndReason
import com.mine.mio.core.domain.session.ReplyCommitActions
import com.mine.mio.core.domain.session.SessionTrace
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.RunOutputArtifact
import com.mine.mio.core.model.RunOutputOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

// 单 run 的回合/步上报口（AgentKernel 内部件）：事实 → RunRecord + 回合相位机 + 内核事件流。
// 纪律：不抛不阻塞；run 已终局的迟到上报自然丢弃。
internal class RunProgress(
    private val runId: RunId,
    private val sessionId: String,
    private var replyAnchor: String?,
    private val lock: Any,
    private val records: ConcurrentHashMap<RunId, RunRecord>,
    private val store: KernelStore,
    private val liveRuns: KernelLiveRegistry,
    private val emit: (KernelEvent) -> Unit,
    traceEvent: (String, String, kotlinx.serialization.json.JsonObject) -> Unit,
    private val receiptsPersisted: () -> Unit = {},
    private val publish: (String) -> Unit,
) : AgentLoopListener {
    val trace = SessionTrace(sessionId, { type, payload -> traceEvent(sessionId, type, payload) }, {
        buildJsonObject { put("runId", runId.value); put("replyId", replyAnchor) }
    })
    override fun onReceiptsPersisted() = synchronized(lock) { receiptsPersisted() }

    override fun onReplyAnchor(replyId: String) {
        replyAnchor = replyId
        liveRuns.update(sessionId, runId) { it.copy(replyId = replyId) }
    }

    override val executionId: String get() = runId.value
    private var childResult: SessionTurnResult? = null
    private var failureMessage: String? = null
    private var finalReply: Pair<String, suspend () -> Unit>? = null
    private val terminalActions = mutableListOf<suspend (AgentStatus) -> Unit>()
    private var outputOrigin: RunOutputOrigin? = null
    private var outputSequence = 0L

    override suspend fun stageFinalReply(messageId: String, write: suspend () -> Unit) {
        check(finalReply == null) { "一次运行只能提交一个最终回复" }
        finalReply = messageId to write
    }

    override suspend fun afterTerminal(action: suspend (AgentStatus) -> Unit) {
        terminalActions.add(action)
    }

    // invokeOnCompletion 也覆盖执行体尚未开始就被取消的任务。
    fun finishAfter(job: Job, scope: CoroutineScope, finish: suspend (Throwable?) -> Unit) {
        job.invokeOnCompletion { cause ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable + trace) { finish(cause) }
            }
        }
    }

    fun terminalRecord(record: RunRecord, state: RunState, unconfirmed: Boolean): RunRecord {
        val finalState = if (unconfirmed && state == RunState.COMPLETED) RunState.FAILED else state
        return record.copy(state = finalState, failureCode = failureCode ?: "RECEIPT_NOT_COMMITTED".takeIf { unconfirmed })
    }

    suspend fun commit(record: RunRecord): RunRecord {
        // 已完整暂存的最终回复在取消窗口仍执行落库提交，避免回复整条消失（C12.3）。
        val reply = finalReply.takeIf { record.state == RunState.COMPLETED || record.state == RunState.CANCELLED }
        val terminal = if (reply == null) record else record.copy(resultMessageId = reply.first)
        val actions = ReplyCommitActions()
        val saved = try {
            withContext(actions) { store.commitTerminal(terminal, reply?.second) }
            terminal
        } catch (failure: Exception) {
            MineLog.w("AgentKernel", "提交运行终态失败", failure)
            onTurnFailed("保存运行结果失败")
            record.copy(state = RunState.FAILED, resultMessageId = null, failureCode = "TERMINAL_COMMIT_FAILED")
                .also(store::saveRun)
        }
        if (saved === terminal) actions.publish { MineLog.w("AgentKernel", "交付回复提交事件失败", it) }
        val status = when (saved.state) {
            RunState.COMPLETED -> AgentStatus.COMPLETED
            RunState.CANCELLED -> AgentStatus.ABORTED
            else -> AgentStatus.FAILED
        }
        terminalActions.forEach { action ->
            try {
                action(status)
            } catch (failure: Exception) {
                MineLog.w("AgentKernel", "运行收尾回调失败", failure)
            }
        }
        return saved
    }

    suspend fun execute(request: TurnRequest, executor: TurnExecutor) {
        outputOrigin = request.context.outputOrigin.takeUnless { request is TurnRequest.Subagent }
        // 必须等齐的子执行由 Job 终态统一投递，包括执行体尚未启动就被取消。
        val bound = if (request is TurnRequest.Subagent && request.spec.requiredParentSessionId != null) {
            request.copy(spec = request.spec.copy(onFinished = { childResult = it }))
        } else request
        try {
            executor.execute(bound, this)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            onTurnFailed(e.message ?: "运行失败")
        }
    }

    suspend fun settleRequiredChild(request: TurnRequest, state: RunState, cause: Throwable?, post: (AgentEvent, String) -> Unit) =
        settleRequiredChild(request, state, cause, childResult, failureMessage, executionId, post)
    private var outcome = RunState.COMPLETED
    fun finalState(cause: Throwable?) = when (cause) {
        null -> outcome
        is kotlinx.coroutines.CancellationException -> RunState.CANCELLED
        else -> RunState.FAILED
    }

    var failureCode: String? = null
        private set

    override fun onRunSkipped(code: String, message: String) {
        outcome = RunState.SKIPPED
        failureCode = code
        if (machine.onFailed()) publishPhase()
        emit(KernelEvent.TurnFailed(sessionId, message, runId))
    }

    private val machine = TurnMachine()
    private var output: AgentOutputKind? = null

    private var lastUsage: com.mine.mio.core.model.TokenUsage? = null

    override fun onTurnStart(turn: Int) {
        if (machine.onTurnStart()) publishPhase()
        report(turn, 0)
        // run 生命周期头事件（方言桥 RUN_STARTED 的内核事实源；此前只在 wire 定义、生产路径从未发过）
        emit(KernelEvent.TurnStarted(sessionId, runId, replyAnchor))
    }

    override fun onStepStart(turn: Int, step: Int) {
        if (machine.onStepStart()) publishPhase()
        report(turn, step)
    }

    override fun onStepEnd(turn: Int, step: Int) = report(turn, step)

    override fun onTools(turn: Int, step: Int, count: Int) {
        if (machine.onTools()) publishPhase()
        report(turn, step)
    }

    override fun onCompleted(result: AgentRunResult) {
        if (machine.onCompleted()) publishPhase()
    }

    override fun onResult(messageId: String?) {
        synchronized(lock) {
            records[runId]?.let { records[runId] = it.copy(resultMessageId = messageId) }
        }
    }

    override fun onTextDelta(text: String) {
        if (text.isNotEmpty()) trackOutput(AgentOutputKind.REPLY)
        emit(KernelEvent.TextDelta(sessionId, text))
    }

    override fun onOutputReady(text: String, artifacts: List<RunOutputArtifact>) = synchronized(lock) {
        if (text.isBlank() && artifacts.isEmpty()) return@synchronized
        if (records[runId]?.state != RunState.RUNNING) return@synchronized
        emit(KernelEvent.OutputReady(sessionId, runId, "${runId.value}/output/${++outputSequence}", text, artifacts, outputOrigin))
    }

    override fun onThinkingDelta(text: String) {
        if (text.isNotEmpty()) trackOutput(AgentOutputKind.THINKING)
        emit(KernelEvent.ThinkingDelta(sessionId, text))
    }

    override fun onToolCallStart(name: String, arguments: String) {
        trackOutput(AgentOutputKind.TOOL)
        emit(KernelEvent.ToolCallStarted(sessionId, name, arguments))
    }

    override fun onToolCallResult(name: String, isError: Boolean, result: String) =
        emit(KernelEvent.ToolCallResult(sessionId, name, isError, result))

    override fun onPartsSnapshot(parts: List<com.mine.mio.core.model.ChatMessagePart>) {
        val search = (parts.lastOrNull() as? com.mine.mio.core.model.ChatMessagePart.WebSearch)?.report
        if (search?.running == true) trackOutput(AgentOutputKind.TOOL)
        else if (!search?.answer.isNullOrBlank()) trackOutput(AgentOutputKind.REPLY)
        emit(KernelEvent.PartsSnapshot(sessionId, parts, replyAnchor))
    }

    override val supportsPartDeltas: Boolean = true

    override fun onPartDeltas(deltas: List<com.mine.mio.core.model.PartDelta>) {
        if (deltas.isEmpty()) return
        emit(KernelEvent.PartDeltas(sessionId, deltas, replyAnchor))
    }

    override fun onLiveStats(usage: com.mine.mio.core.model.TokenUsage, stats: com.mine.mio.core.model.GenerationStats) {
        lastUsage = usage
        emit(KernelEvent.LiveStats(sessionId, usage, stats, replyAnchor))
    }

    override fun onTurnFailed(message: String) {
        outcome = RunState.FAILED
        failureMessage = message
        failureCode = "TURN_FAILED"
        if (machine.onFailed()) publishPhase()
        emit(KernelEvent.TurnFailed(sessionId, message, runId))
    }

    // 回合中断终局（AgentLoop 的 CancellationException 出口调这里）：取消不是错误，尾事件照发。
    override fun onTurnAborted() {
        outcome = RunState.CANCELLED
    }

    // run 生命周期尾事件单点（reason 三态共用；messageId = 上报时已知的终局产物 id，缺席 = 尚未知）。
    fun emitTerminal(record: RunRecord) {
        val reason = when (record.state) {
            RunState.COMPLETED -> TurnEndReason.COMPLETED
            RunState.CANCELLED -> TurnEndReason.ABORTED
            RunState.SKIPPED -> "skipped"
            else -> TurnEndReason.FAILED
        }
        val messageId = record.resultMessageId
        trace.event("run/end") { put("status", reason); put("messageId", messageId); put("durationMs", trace.elapsed()); put("error", failureMessage) }
        emit(KernelEvent.TurnEnded(sessionId, runId, reason, messageId, lastUsage, replyAnchor))
    }

    override fun onNodeStarted(name: String) {
        emit(KernelEvent.NodeStarted(sessionId, name))
        liveRuns.update(sessionId, runId) { it.copy(flowNode = name) }
    }

    override fun onNodeEnded(name: String) = emit(KernelEvent.NodeEnded(sessionId, name))

    override fun onActivityStarted(hookId: String, stage: String, label: String) {
        emit(KernelEvent.ActivityStarted(sessionId, hookId, stage, label))
        liveRuns.update(sessionId, runId) { it.copy(activity = KernelActivity(hookId, stage, label)) }
    }

    override fun onActivityEnded(hookId: String, stage: String) {
        emit(KernelEvent.ActivityEnded(sessionId, hookId, stage))
        liveRuns.update(sessionId, runId) { current ->
            if (current.activity?.hookId == hookId && current.activity.stage == stage) current.copy(activity = null)
            else current
        }
    }

    override fun onHookExecuted(record: com.mine.mio.core.domain.lifecycle.HookExecutionRecord) {
        val sid = record.sessionId?.takeIf { it.isNotBlank() } ?: sessionId
        emit(
            KernelEvent.HookExecuted(
                sessionId = sid,
                hookId = record.hookId,
                event = record.event,
                outcome = record.outcome.name.lowercase(),
                durationMs = record.durationMs,
                detail = record.detail,
                runId = record.runId?.takeIf { it.isNotBlank() }?.let(::RunId) ?: runId,
            ),
        )
    }

    override fun onFirstToken() {
        if (machine.onFirstToken()) publishPhase()
    }

    override fun onRoundAwaiting() {
        if (machine.onRoundAwaiting()) publishPhase()
    }

    override fun onModelChanged(fromModelId: String, toModelId: String) {
        emit(KernelEvent.ModelChanged(sessionId, fromModelId, toModelId))
    }

    override fun onRetry(attempt: Int, maxAttempts: Int, reason: String, delayMs: Long) {
        liveRuns.update(sessionId, runId) {
            it.copy(retry = KernelRetry(attempt, maxAttempts, reason, delayMs))
        }
    }

    private fun publishPhase() {
        if (machine.phase != TurnPhase.STREAMING) output = null
        liveRuns.update(sessionId, runId) {
            it.copy(
                phase = machine.phase,
                output = output,
                retry = if (machine.phase == TurnPhase.AWAITING_FIRST) it.retry else null,
            )
        }
    }

    private fun trackOutput(kind: AgentOutputKind) {
        if (machine.phase != TurnPhase.STREAMING || output == kind) return
        output = kind
        liveRuns.update(sessionId, runId) { it.copy(output = kind) }
    }

    private fun report(turn: Int, step: Int) {
        synchronized(lock) {
            val rec = records[runId] ?: return
            // 已取消/已结束的迟到上报不得覆盖新状态
            if (rec.state != RunState.RUNNING) return
            records[runId] = rec.copy(turn = turn, step = step)
            store.saveRun(records.getValue(runId))
            publish(sessionId)
        }
    }
}
