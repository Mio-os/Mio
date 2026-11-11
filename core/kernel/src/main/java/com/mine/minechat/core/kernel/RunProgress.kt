package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.AgentRunResult
import java.util.concurrent.ConcurrentHashMap

// 单 run 的回合/步上报口（AgentKernel 内部件）：事实 → RunRecord + 回合相位机 + 内核事件流。
// 纪律：不抛不阻塞；run 已终局的迟到上报自然丢弃。
internal class RunProgress(
    private val runId: RunId,
    private val sessionId: String,
    private val lock: Any,
    private val records: ConcurrentHashMap<RunId, RunRecord>,
    private val store: KernelStore,
    private val liveRuns: KernelLiveRegistry,
    private val emit: (KernelEvent) -> Unit,
    private val publish: (String) -> Unit,
) : AgentLoopListener {

    // 本 run 的回合相位机（T8.1：KernelLive.phase 唯一驱动源）
    private val machine = TurnMachine()

    override fun onTurnStart(turn: Int) {
        if (machine.onTurnStart()) publishPhase()
        report(turn, 0)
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

    // 回合正常收口（取消/失败不进这里）
    override fun onCompleted(result: AgentRunResult) {
        if (machine.onCompleted()) publishPhase()
    }

    // 终局产物：助手消息的 DB id（调用方据此查库取内容）。
    override fun onResult(messageId: String?) {
        synchronized(lock) {
            records[runId]?.let { records[runId] = it.copy(resultMessageId = messageId) }
        }
    }

    // ---- 流式事件（转发到 SharedFlow） ----
    override fun onTextDelta(text: String) = emit(KernelEvent.TextDelta(sessionId, text))

    override fun onThinkingDelta(text: String) = emit(KernelEvent.ThinkingDelta(sessionId, text))

    override fun onToolCallStart(name: String, arguments: String) =
        emit(KernelEvent.ToolCallStarted(sessionId, name, arguments))

    override fun onToolCallResult(name: String, isError: Boolean, result: String) =
        emit(KernelEvent.ToolCallResult(sessionId, name, isError, result))

    override fun onPartsSnapshot(parts: List<com.mine.minechat.core.model.ChatMessagePart>) =
        emit(KernelEvent.PartsSnapshot(sessionId, parts))

    override fun onLiveStats(usage: com.mine.minechat.core.model.TokenUsage, stats: com.mine.minechat.core.model.GenerationStats) =
        emit(KernelEvent.LiveStats(sessionId, usage, stats))

    override fun onTurnFailed(message: String) {
        if (machine.onFailed()) publishPhase()
        emit(KernelEvent.TurnFailed(sessionId, message))
    }

    override fun onNodeStarted(name: String) {
        emit(KernelEvent.NodeStarted(sessionId, name))
        liveRuns.update(sessionId) { it.copy(flowNode = name) } // 节点进度也是内核事实
    }

    override fun onNodeEnded(name: String) = emit(KernelEvent.NodeEnded(sessionId, name))

    // ---- 回合相位事实 → 状态机单一真相 ----
    override fun onFirstToken() {
        if (machine.onFirstToken()) publishPhase()
    }

    override fun onRoundAwaiting() {
        if (machine.onRoundAwaiting()) publishPhase()
    }

    // 步边界换模事实（T8.2：中途改模型在哪个请求边界生效——审计面事件）。
    override fun onModelChanged(fromModelId: String, toModelId: String) {
        emit(KernelEvent.ModelChanged(sessionId, fromModelId, toModelId))
    }

    // 瞬态重试事实 → 在飞态（UI 派生「重试 n/m · 原因」）；相位不动（仍是等首字），
    // 熄灭由 publishPhase 单点收口：离开 AWAITING_FIRST 即视为本次尝试已有进展/已终局。
    override fun onRetry(attempt: Int, maxAttempts: Int, reason: String, delayMs: Long) {
        liveRuns.update(sessionId) {
            it.copy(retry = KernelRetry(attempt, maxAttempts, reason, delayMs))
        }
    }

    private fun publishPhase() {
        liveRuns.update(sessionId) {
            it.copy(
                phase = machine.phase,
                retry = if (machine.phase == TurnPhase.AWAITING_FIRST) it.retry else null,
            )
        }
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
