package com.mine.mio.core.kernel

import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.TurnRequest
import java.util.ArrayDeque

// 单会话调度状态槽：收敛原分散的 8 张表（active/queues/drainHeld/reservedSends/handoffs/interrupted/reconfiguring），
// 由 AgentKernel 临界区锁保护；所有会话模式迁移在此唯一收口。
internal class SessionSlot(val sessionId: String) {
    data class Handoff(val owner: RunId, val input: PendingInput)

    sealed interface FinishOutcome {
        data object None : FinishOutcome
        data object ContinueDrain : FinishOutcome
        data class StartHandoff(val input: PendingInput) : FinishOutcome
    }

    var mode: SessionMode = SessionMode.IDLE
        private set
    var stopReason: StopReason? = null
        private set
    var activeRunId: RunId? = null
        private set
    var preparingToken: String? = null
        private set
    var preparingPrevStop: StopReason? = null
        private set
    var handoff: Handoff? = null
        private set
    private var suspendDepth: Int = 0
    private var suspendedPrevStop: StopReason? = null
    val deferredNonSend = ArrayDeque<Pair<RunId, TurnRequest>>()

    val isDestroyed: Boolean get() = mode == SessionMode.DESTROYED
    val isSuspended: Boolean get() = suspendDepth > 0
    val isReserved: Boolean get() = preparingToken != null || handoff != null
    // 硬停止态（用户停止 / 回执提交失败）：拦自动续跑与非交互提交；崩溃恢复仅拦自动续跑，允许显式新提交。
    val isHardStopped: Boolean get() =
        (mode == SessionMode.STOPPED && stopReason != StopReason.CRASH_RECOVERED) ||
            (mode == SessionMode.STOPPING && handoff == null) ||
            (mode == SessionMode.SUSPENDED && suspendedPrevStop != null && suspendedPrevStop != StopReason.CRASH_RECOVERED)
    val isStopped: Boolean get() = mode == SessionMode.STOPPED ||
        (mode == SessionMode.STOPPING && handoff == null) ||
        (mode == SessionMode.SUSPENDED && suspendedPrevStop != null)
    val canAutoDrain: Boolean get() = mode == SessionMode.IDLE && activeRunId == null &&
        preparingToken == null && handoff == null && suspendDepth == 0

    fun ownsPreparing(token: String?): Boolean = token != null && preparingToken == token

    fun beginPreparing(token: String): Boolean {
        if (isDestroyed || isSuspended || isReserved) return false
        if (mode != SessionMode.IDLE && mode != SessionMode.STOPPED &&
            !(mode == SessionMode.STOPPING && handoff == null)
        ) return false
        preparingPrevStop = when (mode) {
            SessionMode.STOPPED -> stopReason
            SessionMode.STOPPING -> stopReason ?: StopReason.USER_STOP
            else -> null
        }
        preparingToken = token
        if (activeRunId == null) {
            mode = SessionMode.PREPARING
            stopReason = null
        }
        return true
    }

    // 消费预约槽：若原为停止态，仅 userInitiated=true 允许解除停止态；返回 (是否持有槽位, 是否从停止/崩溃恢复态唤醒)。
    fun consumePreparing(token: String?, userInitiated: Boolean): Pair<Boolean, Boolean> {
        if (token == null || preparingToken != token) return false to false
        val prevStop = preparingPrevStop
        preparingToken = null
        preparingPrevStop = null
        if (prevStop != null && !userInitiated) {
            if (activeRunId == null && suspendDepth == 0 && !isDestroyed) {
                mode = SessionMode.STOPPED
                stopReason = prevStop
            }
            return true to false
        }
        stopReason = null
        if (activeRunId == null && suspendDepth == 0 && !isDestroyed) mode = SessionMode.IDLE
        return true to (prevStop != null)
    }

    // 中途取消/失败释放预约槽：若原是停止态则回退，否则回 IDLE（返回 true 表示可尝试继续排空）。
    fun abortPreparing(token: String): Boolean {
        if (preparingToken != token) return false
        val prevStop = preparingPrevStop
        preparingToken = null
        preparingPrevStop = null
        if (isDestroyed || isSuspended || activeRunId != null) return false
        return if (prevStop != null) {
            mode = SessionMode.STOPPED
            stopReason = prevStop
            false
        } else {
            mode = SessionMode.IDLE
            stopReason = null
            true
        }
    }

    fun onRunStarted(runId: RunId) {
        activeRunId = runId
        mode = SessionMode.RUNNING
        stopReason = null
    }

    // 用户显式停止：撤销预约/交接并转入 STOPPING（有在飞）或 STOPPED（空闲）；维护中记录待恢复停止因。
    fun onUserStop(onHandoffCancelled: (PendingInput) -> Unit) {
        if (isDestroyed) return
        preparingToken = null
        preparingPrevStop = null
        cancelHandoff(onHandoffCancelled)
        when {
            isSuspended -> suspendedPrevStop = StopReason.USER_STOP
            activeRunId != null -> {
                mode = SessionMode.STOPPING
                stopReason = StopReason.USER_STOP
            }
            else -> {
                mode = SessionMode.STOPPED
                stopReason = StopReason.USER_STOP
            }
        }
    }

    fun resume(): Boolean {
        if (mode != SessionMode.STOPPED) return false
        mode = SessionMode.IDLE
        stopReason = null
        return true
    }

    fun onCrashRecovered() {
        if (mode == SessionMode.IDLE && activeRunId == null && !isReserved && !isSuspended) {
            mode = SessionMode.STOPPED
            stopReason = StopReason.CRASH_RECOVERED
        }
    }

    fun reserveHandoff(owner: RunId, input: PendingInput): Boolean {
        if (mode != SessionMode.RUNNING || activeRunId != owner || isReserved || isSuspended) return false
        handoff = Handoff(owner, input)
        mode = SessionMode.STOPPING
        stopReason = null
        return true
    }

    fun selectedHandoff(owner: RunId): PendingInput? = handoff?.takeIf { it.owner == owner }?.input

    fun cancelHandoff(onHandoffCancelled: (PendingInput) -> Unit) {
        handoff?.let {
            handoff = null
            onHandoffCancelled(it.input)
        }
    }

    fun onRunFinished(runId: RunId, receiptCommitFailed: Boolean): FinishOutcome {
        if (activeRunId != runId) return FinishOutcome.None
        activeRunId = null
        if (isDestroyed) return FinishOutcome.None
        if (isSuspended) {
            if (receiptCommitFailed) suspendedPrevStop = StopReason.RECEIPT_COMMIT_FAILED
            return FinishOutcome.None
        }
        val selected = handoff?.takeIf { it.owner == runId }
        if (selected != null) {
            handoff = null
            return FinishOutcome.StartHandoff(selected.input)
        }
        if (preparingToken != null) {
            mode = SessionMode.PREPARING
            stopReason = null
            return FinishOutcome.None
        }
        if (receiptCommitFailed) {
            mode = SessionMode.STOPPED
            stopReason = StopReason.RECEIPT_COMMIT_FAILED
            return FinishOutcome.None
        }
        if (mode == SessionMode.STOPPING) {
            mode = SessionMode.STOPPED
            stopReason = stopReason ?: StopReason.USER_STOP
            return FinishOutcome.None
        }
        mode = SessionMode.IDLE
        stopReason = null
        return FinishOutcome.ContinueDrain
    }

    // 进入临时维护态（切工作区/改目录）：保存先前的停止态以便 finally 原样还原，绝不泄漏 STOPPED。
    fun enterSuspended(onHandoffCancelled: (PendingInput) -> Unit): RunId? {
        check(!isSuspended) { "正在切换工作区。" }
        if (isDestroyed) return null
        suspendedPrevStop = when {
            mode == SessionMode.STOPPED -> stopReason
            mode == SessionMode.STOPPING && handoff == null -> stopReason ?: StopReason.USER_STOP
            else -> null
        }
        preparingToken = null
        preparingPrevStop = null
        cancelHandoff(onHandoffCancelled)
        suspendDepth = 1
        mode = SessionMode.SUSPENDED
        stopReason = null
        return activeRunId
    }

    // 退出临时维护态：原样恢复先前的 IDLE 或 STOPPED；返回 true 表示可尝试恢复排空。
    fun exitSuspended(): Boolean {
        if (suspendDepth == 0) return false
        suspendDepth = 0
        if (isDestroyed) return false
        val prevStop = suspendedPrevStop
        suspendedPrevStop = null
        if (activeRunId != null) {
            mode = SessionMode.STOPPING
            stopReason = prevStop ?: StopReason.USER_STOP
            return false
        }
        return if (prevStop != null) {
            mode = SessionMode.STOPPED
            stopReason = prevStop
            false
        } else {
            mode = SessionMode.IDLE
            stopReason = null
            true
        }
    }

    // 标记销毁并切断后续调度，返回仍在飞的 runId 供调用方取消。
    fun markDestroyed(onHandoffCancelled: (PendingInput) -> Unit): RunId? {
        val running = activeRunId
        activeRunId = null
        preparingToken = null
        preparingPrevStop = null
        suspendedPrevStop = null
        suspendDepth = 0
        cancelHandoff(onHandoffCancelled)
        deferredNonSend.clear()
        mode = SessionMode.DESTROYED
        stopReason = null
        return running
    }
}
