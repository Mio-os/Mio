package com.mine.mio.core.kernel

import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.RunSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.put

// AgentKernel 内部执行/恢复/交互编排与生命周期清场（自 AgentKernel.kt 拆出守 300 行硬门）。

internal suspend fun AgentKernel.executeInteractive(
    sessionId: String,
    token: String,
    prepare: suspend () -> TurnRequest?,
): InteractiveResult {
    if (token.isBlank()) return InteractiveResult.Rejected(RejectReason.NOTHING_TO_RUN)
    val initialReject = synchronized(lock) {
        val s = routing.slot(sessionId)
        when {
            s.isDestroyed -> RejectReason.DESTROYED
            s.isSuspended -> RejectReason.SUSPENDED
            !s.beginPreparing(token) -> RejectReason.BUSY
            else -> { publish(sessionId); null }
        }
    }
    if (initialReject != null) return InteractiveResult.Rejected(initialReject)
    return try {
        if (!awaitSendingSlot(sessionId, token)) return InteractiveResult.Rejected(RejectReason.CANCELLED_BY_STOP)
        val request = prepare() ?: return InteractiveResult.Rejected(RejectReason.NOTHING_TO_RUN)
        synchronized(lock) {
            val s = routing.slot(sessionId)
            if (s.isDestroyed) return@synchronized InteractiveResult.Rejected(RejectReason.DESTROYED)
            if (s.isSuspended) return@synchronized InteractiveResult.Rejected(RejectReason.SUSPENDED)
            if (!s.ownsPreparing(token) || request.replyId != token) {
                return@synchronized InteractiveResult.Rejected(RejectReason.CANCELLED_BY_STOP)
            }
            InteractiveResult.Started(submit(request))
        }
    } finally {
        releaseUserSend(sessionId, token)
    }
}

internal suspend fun AgentKernel.runSuspended(
    sessionIds: Set<String>,
    staleBindingFilter: ((String) -> String?)?,
    block: suspend () -> Unit,
) {
    val runs = synchronized(lock) {
        check(sessionIds.none { slots[it]?.isSuspended == true }) { "正在切换工作区。" }
        sessionIds.mapNotNull { id ->
            val running = routing.slot(id).enterSuspended { routing.finishHandoff(id, it, started = false) }
            publish(id)
            running?.also { cancel(it) }
        }
    }
    try {
        check(withTimeoutOrNull(5_000) { runs.forEach { await(it) }; true } == true) { "等待会话停止超时" }
        block()
    } finally {
        synchronized(lock) {
            sessionIds.forEach { id ->
                staleBindingFilter?.let { routing.dropStaleWorkspaceItems(id, it(id)) }
                if (slots[id]?.exitSuspended() == true) continueLocked(id) else publish(id)
            }
        }
    }
}

internal fun AgentKernel.restoreSnapshot(snapshot: KernelSnapshot) {
    val fixed = mutableListOf<RunRecord>()
    synchronized(lock) {
        snapshot.runs.forEach { rec ->
            if (records.containsKey(rec.runId)) return@forEach
            val state = if (rec.state == RunState.RUNNING || rec.state == RunState.QUEUED) RunState.INTERRUPTED else rec.state
            val restored = rec.copy(state = state)
            records[rec.runId] = restored
            if (rec.state != state) fixed += restored
        }
        snapshot.inboxes.forEach { (sid, items) -> routing.restoreInbox(sid, items) }
        snapshot.goals.forEach { (sid, goal) -> goalStore.restore(sid, goal) }
        snapshot.runs.groupBy { it.sessionId }.forEach { (sid, runs) ->
            val latest = runs.maxBy { it.startedAt }.runId
            if (slots[sid]?.activeRunId == null && records[latest]?.state == RunState.INTERRUPTED) {
                routing.slot(sid).onCrashRecovered()
            }
            publish(sid)
        }
    }
    fixed.forEach { store.saveRun(it); traceState(it, "run/recovered") }
}

internal fun AgentKernel.purgeSessionLocked(sessionId: String) {
    unregisterCascadeChildLocked(sessionId)
    activeChildrenByParent.remove(sessionId)
    val running = slots.remove(sessionId)?.markDestroyed { routing.finishHandoff(sessionId, it, started = false) }
    running?.let { jobs.remove(it)?.cancel() }
    records.values.removeIf { rec ->
        (rec.sessionId == sessionId).also { if (it) done.remove(rec.runId)?.complete(Unit) }
    }
    inboxes.remove(sessionId)
    goalStore.remove(sessionId)
    liveRuns.forget(sessionId)
    signals.forget(sessionId)
    store.forgetSession(sessionId)
    views.remove(sessionId)?.value = SessionView(sessionId)
}

internal fun AgentKernel.startLocked(
    runId: RunId,
    request: TurnRequest,
    exec: TurnExecutor,
    handoffInput: PendingInput? = null,
) {
    if (request.context.userInitiated) goalStore.bind(request.sessionId, request.context.continuation())
    if (request is TurnRequest.Subagent && request.spec.cascadeStopWithParent) {
        val parentId = request.spec.parentSessionId?.takeIf(String::isNotBlank)
        if (parentId != null && parentId != request.sessionId) {
            registerCascadeChildLocked(parentId, request.sessionId)
        }
    }
    routing.slot(request.sessionId).onRunStarted(runId)
    records[runId] = records.getValue(runId).copy(state = RunState.RUNNING, startedAt = nowMs(), handoffInputId = handoffInput?.id)
    store.saveRun(records.getValue(runId))
    val progress = runProgress(runId, request.sessionId, request.replyId)
    progress.trace.event("run/start") { put("source", request.source.name) }
    val job = scope.launch(
        progress.trace + com.mine.mio.core.domain.session.RequestSnapshot(sessionRecorder::snapshot),
        start = CoroutineStart.LAZY,
    ) { progress.execute(request, exec) }
    jobs[runId] = job
    if (handoffInput != null) routing.finishHandoff(request.sessionId, handoffInput, started = true)
    liveRuns.start(request.sessionId, runId, request.replyId)
    publish(request.sessionId)
    progress.finishAfter(job, scope) { cause ->
        try {
            val state = finishRun(request.sessionId, runId, progress.finalState(cause), progress)
            progress.settleRequiredChild(request, state, cause, ::postSubagentReceipt)
        } finally {
            done.remove(runId)?.complete(Unit)
        }
    }
    job.start()
}

private fun AgentKernel.runProgress(runId: RunId, sessionId: String, replyId: String?) = RunProgress(
    runId = runId, sessionId = sessionId, replyAnchor = replyId, traceEvent = sessionRecorder::custom,
    lock = lock, records = records, store = store, liveRuns = liveRuns, emit = signals::emit,
    receiptsPersisted = { if (slots[sessionId]?.activeRunId == runId) inboxFor(sessionId).finishReceipts(persisted = true) },
    publish = { publish(it) },
)

private suspend fun AgentKernel.finishRun(sessionId: String, runId: RunId, state: RunState, progress: RunProgress): RunState {
    val (terminal, unconfirmed, settledParentId) = synchronized(lock) {
        jobs.remove(runId)
        val freedParent = unregisterCascadeChildLocked(sessionId)
        val s = slots[sessionId] ?: return state
        if (s.activeRunId != runId) return state
        val rec = records[runId] ?: return state
        val returned = inboxes[sessionId]?.finishReceipts(persisted = false) == true
        val failedReceipts = returned && !(state == RunState.CANCELLED && s.selectedHandoff(runId) != null)
        Triple(progress.terminalRecord(rec, state, failedReceipts), failedReceipts, freedParent)
    }
    val saved = progress.commit(terminal)
    val settledEvents = mutableListOf<Triple<String, RunId, RunState>>()
    synchronized(lock) {
        val s = slots[sessionId] ?: return saved.state
        if (s.activeRunId != runId) return saved.state
        records[runId] = saved
        pruneTerminalRunsLocked()
        progress.emitTerminal(saved)
        liveRuns.end(sessionId, runId)
        when (val next = s.onRunFinished(runId, receiptCommitFailed = unconfirmed)) {
            SessionSlot.FinishOutcome.None -> publish(sessionId)
            SessionSlot.FinishOutcome.ContinueDrain -> continueLocked(sessionId)
            is SessionSlot.FinishOutcome.StartHandoff -> {
                val exec = executor
                if (exec == null || !scope.isActive) {
                    routing.finishHandoff(sessionId, next.input, started = false)
                    publish(sessionId)
                } else {
                    val (id, req) = routing.runForInput(sessionId, next.input)
                    startLocked(id, req, exec, next.input)
                }
            }
        }
        if (isSessionSettledLocked(sessionId)) {
            settledEvents += Triple(sessionId, runId, saved.state)
        }
        if (settledParentId != null && isSessionSettledLocked(settledParentId)) {
            val parentLastRun = records.values
                .filter { it.sessionId == settledParentId }
                .maxByOrNull { it.startedAt }
            settledEvents += Triple(
                settledParentId,
                parentLastRun?.runId ?: runId,
                parentLastRun?.state ?: saved.state,
            )
        }
    }
    val settledCallback = onSessionSettled
    if (settledCallback != null && settledEvents.isNotEmpty()) {
        settledEvents.forEach { (sid, lastId, st) ->
            scope.launch {
                runCatching { settledCallback(sid, lastId, st) }
                    .onFailure { com.mine.mio.core.model.log.MineLog.w("AgentKernel", "onSessionSettled 失败：$sid", it) }
            }
        }
    }
    return saved.state
}

private fun AgentKernel.isSessionSettledLocked(sessionId: String): Boolean {
    val s = slots[sessionId] ?: return false
    if (s.activeRunId != null || s.isDestroyed || s.deferredNonSend.isNotEmpty()) return false
    if (activeChildrenByParent[sessionId]?.isNotEmpty() == true) return false
    val inbox = inboxes[sessionId]
    if (inbox != null && (inbox.turns.value.isNotEmpty() || inbox.steers.value.isNotEmpty())) return false
    return true
}

internal fun AgentKernel.continueLocked(sessionId: String, userInput: List<ChatMessagePart>? = null) {
    val exec = executor
    val s = routing.slot(sessionId)
    val available = exec != null && s.canAutoDrain
    val next = routing.nextRun(sessionId, available, userInput) { item ->
        item.source != RunSource.GOAL || goalStore.get(sessionId)?.status == Goal.Status.ACTIVE
    }
    if (next != null && exec != null) startLocked(next.first, next.second, exec) else publish(sessionId)
}

internal fun AgentKernel.registerCascadeChildLocked(parentSessionId: String, childSessionId: String) {
    unregisterCascadeChildLocked(childSessionId)
    childParentBinding[childSessionId] = parentSessionId
    activeChildrenByParent.getOrPut(parentSessionId) { linkedSetOf() }.add(childSessionId)
}

internal fun AgentKernel.unregisterCascadeChildLocked(childSessionId: String): String? {
    val parentId = childParentBinding.remove(childSessionId) ?: return null
    var lastRemoved = false
    activeChildrenByParent[parentId]?.let { set ->
        set.remove(childSessionId)
        if (set.isEmpty()) {
            activeChildrenByParent.remove(parentId)
            lastRemoved = true
        }
    }
    return if (lastRemoved) parentId else null
}

private const val MAX_TERMINAL_RUNS_IN_MEMORY = 500

internal fun AgentKernel.pruneTerminalRunsLocked() {
    val terminal = records.values.filter { it.state != RunState.RUNNING && it.state != RunState.QUEUED }
    if (terminal.size <= MAX_TERMINAL_RUNS_IN_MEMORY) return
    terminal.sortedBy { it.startedAt }
        .take(terminal.size - MAX_TERMINAL_RUNS_IN_MEMORY)
        .forEach { old ->
            records.remove(old.runId)
            done.remove(old.runId)?.complete(Unit)
        }
}
