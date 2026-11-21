package com.mine.minechat.core.kernel
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import com.mine.minechat.core.agent.SessionInbox
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.session.SubagentSettlement
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.put
class AgentKernel(
    private val scope: CoroutineScope,
    private val store: KernelStore = KernelStore.Noop,
    nowMs: () -> Long = System::currentTimeMillis,
) : KernelApi {

    var sessionRecorder: com.mine.minechat.core.session.SessionRecorder = com.mine.minechat.core.session.SessionRecorder.Noop
    var executor: TurnExecutor? = null

    private val lock = Any()
    private val views = ConcurrentHashMap<String, MutableStateFlow<SessionView>>()
    private val records = ConcurrentHashMap<RunId, RunRecord>()
    private val queues = ConcurrentHashMap<String, ArrayDeque<Pair<RunId, TurnRequest>>>()
    private val active = ConcurrentHashMap<String, RunId>()
    private val jobs = ConcurrentHashMap<RunId, Job>()
    private val done = ConcurrentHashMap<RunId, CompletableDeferred<Unit>>()
    private val liveRuns = KernelLiveRegistry()
    private val routing = KernelTurnRouting(records, done, active, queues, ::inboxFor, store, ::now, ::publish, { record, type -> traceState(record, type) })
    private val inboxes = ConcurrentHashMap<String, SessionInbox>()
    private val interrupted = ConcurrentHashMap<String, RunId>()
    private val goalStore = KernelGoalStore(store, scope, nowMs)
    private val recovery = KernelRecovery(scope) { restore(store.load()) }
    private val signals = KernelRunSignals()
    val events = signals.events
    val wireEvents = signals.wireEvents

    override fun inboxFor(sessionId: String): SessionInbox =
        inboxes.getOrPut(sessionId) { SessionInbox { items -> store.saveInbox(sessionId, items) } }

    override fun goalFor(sessionId: String): com.mine.minechat.core.domain.tool.GoalAccess = goalStore.access(sessionId)

    fun observeGoal(sessionId: String): StateFlow<com.mine.minechat.core.model.Goal?> = goalStore.observe(sessionId)

    internal val hostPorts = KernelHostPorts(cancelAndForget = { sid -> cancelSession(sid); forget(sid) })
    var createSessionFn: (suspend (String) -> String?)? by hostPorts::createSessionFn
    var deleteSessionFn: (suspend (String) -> Unit)? by hostPorts::deleteSessionFn
    suspend fun createSession(assistantId: String): String? = hostPorts.createSession(assistantId)
    suspend fun deleteSession(sessionId: String) = hostPorts.deleteSession(sessionId)
    var listAssistantsFn: (suspend () -> List<com.mine.minechat.core.model.Assistant>)? by hostPorts::listAssistantsFn
    var listSessionsFn: (suspend (String?) -> List<com.mine.minechat.core.model.ChatSession>)? by hostPorts::listSessionsFn
    var getTimelineFn: (suspend (String) -> List<com.mine.minechat.core.model.ChatMessage>)? by hostPorts::getTimelineFn
    suspend fun listAssistants() = hostPorts.listAssistants()
    suspend fun listSessions(assistantId: String? = null) = hostPorts.listSessions(assistantId)
    suspend fun getTimeline(sessionId: String) = hostPorts.getTimeline(sessionId)
    private val reconfiguring = mutableSetOf<String>()
    override fun submit(request: TurnRequest): RunId = submit(request, null)
    fun submit(request: TurnRequest, reservedRun: RunId?): RunId = synchronized(lock) {
        if (reservedRun != null && records.containsKey(reservedRun)) return@synchronized reservedRun
        val exec = checkNotNull(executor) { "TurnExecutor not configured" }
        val sid = request.sessionId
        check(sid !in reconfiguring) { "正在切换工作区，请稍后重试。" }
        val resuming = routing.isHeld(sid) || interrupted.containsKey(sid)
        val ownedSlot = routing.admit(request)
        val defer = routing.reserved(sid) || routing.isHeld(sid)
        if (request is TurnRequest.Send && request.persistedUserId == null && request.workspaceBindingId == null &&
            (defer || routing.busy(sid, includeQueued = !ownedSlot))
        ) return@synchronized routing.routeBusySend(request, reservedRun)
        val runId = routing.registerQueued(sid, request.source, reservedRun)
        if (active[sid] != null || defer) {
            queues.getOrPut(sid) { ArrayDeque() }.add(runId to request)
            publish(sid)
        } else startLocked(runId, if (resuming) routing.prepareResume(request) else request, exec)
        runId
    }

    fun submitIfIdle(request: TurnRequest): RunId? = synchronized(lock) {
        val sid = request.sessionId
        val required = request is TurnRequest.Subagent && request.spec.requiredParentSessionId != null
        if (sid in reconfiguring || sessionIdView(sid).state != SessionState.IDLE ||
            (required && (routing.isHeld(sid) || routing.reserved(sid)))) null
        else submit(request)
    }

    suspend fun enqueueUserInput(sessionId: String, parts: List<ChatMessagePart>): Boolean {
        if (parts.isEmpty()) return false
        recovery.admitInput { synchronized(lock) { continueLocked(sessionId, parts) } }
        return true
    }
    fun postSubagentReceipt(event: AgentEvent, executionId: String) = synchronized(lock) {
        val sid = event.sessionId
        inboxFor(sid).offerReceipt(SubagentSettlement.receiptId(event.jobId, executionId), listOf(ChatMessagePart.Text(event.text)), event.context)
        continueLocked(sid)
    }

    fun reserveUserSend(sessionId: String, token: String): Boolean = synchronized(lock) {
        sessionId !in reconfiguring && routing.reserveSend(sessionId, token)
    }

    fun submitReservedSend(request: TurnRequest, token: String): RunId? = synchronized(lock) {
        if (request.replyId == token && routing.ownsSend(request.sessionId, token)) submit(request) else null
    }

    fun isSendHeld(sessionId: String): Boolean = routing.isHeld(sessionId)

    suspend fun awaitSendingSlot(sessionId: String, token: String): Boolean {
        synchronized(lock) { active[sessionId]?.let { done[it] } }?.await()
        return synchronized(lock) { routing.ownsSend(sessionId, token) }
    }

    fun releaseUserSend(sessionId: String, token: String) = synchronized(lock) {
        if (routing.releaseSend(sessionId, token)) continueLocked(sessionId)
    }

    fun submitWorkspaceEvent(request: TurnRequest.Send): Boolean = synchronized(lock) {
        if (request.sessionId in reconfiguring) false else { submit(request); true }
    }

    override fun cancel(runId: RunId): Boolean = synchronized(lock) {
        val job = jobs.remove(runId)
        if (job != null) job.cancel() else if (!routing.cancelQueued(runId)) return false
        goalStore.disarmIfGoalRun(records[runId])
        true
    }

    fun stopAndSendPending(sessionId: String, expectedRunId: RunId, pendingId: String): Boolean = synchronized(lock) {
        val job = jobs[expectedRunId] ?: return false
        if (active[sessionId] != expectedRunId || job.isCompleted || job.isCancelled ||
            executor == null || !scope.isActive || sessionId in reconfiguring) return false
        if (!routing.reserveHandoff(sessionId, expectedRunId, pendingId)) return false
        cancel(expectedRunId)
        true
    }

    override fun cancelSession(sessionId: String): RunId? {
        val running = synchronized(lock) { active[sessionId] }
        return running?.takeIf { cancel(it) }
    }

    suspend fun reconfigureSessions(ids: Set<String>, change: suspend () -> Unit) {
        val runs = synchronized(lock) {
            check(ids.none { it in reconfiguring }) { "正在切换工作区。" }
            reconfiguring.addAll(ids)
            ids.mapNotNull { id ->
                routing.hold(id)
                active[id]?.also { cancel(it) }
            }
        }
        try {
            check(kotlinx.coroutines.withTimeoutOrNull(5_000) { runs.forEach { await(it) }; true } == true) { "等待会话停止超时" }
            change()
        } finally {
            synchronized(lock) { reconfiguring.removeAll(ids) }
        }
    }

    fun cancelSessionAndHold(sessionId: String): RunId? = synchronized(lock) {
        routing.hold(sessionId)
        routing.cancelReservedSend(sessionId)
        cancelSession(sessionId)
    }

    override fun observe(sessionId: String): StateFlow<SessionView> =
        views.getOrPut(sessionId) { MutableStateFlow(sessionIdView(sessionId)) }.asStateFlow()

    suspend fun snapshot(sessionId: String): SessionSnapshot = SessionSnapshot(
        view = observe(sessionId).value,
        live = liveRuns.liveFor(sessionId).value,
        timeline = getTimelineFn?.invoke(sessionId) ?: emptyList(),
    )
    fun liveFor(sessionId: String): StateFlow<KernelLive?> = liveRuns.liveFor(sessionId)
    override suspend fun await(runId: RunId) {
        done[runId]?.await()
    }
    override fun runs(): List<RunRecord> = records.values.toList()
    override fun getRun(runId: RunId) = records[runId]
    suspend fun recover() = recovery.await()
    private fun restore(snapshot: KernelSnapshot) {
        val fixed = mutableListOf<RunRecord>()
        synchronized(lock) {
            snapshot.runs.forEach { rec ->
                if (records.containsKey(rec.runId)) return@forEach
                val state = if (rec.state == RunState.RUNNING || rec.state == RunState.QUEUED) RunState.INTERRUPTED else rec.state
                val restored = rec.copy(state = state)
                records[rec.runId] = restored
                if (state == RunState.INTERRUPTED) {
                    if (rec.state != state) fixed += restored
                    if (active[rec.sessionId] == null) interrupted[rec.sessionId] = rec.runId
                }
            }
            snapshot.inboxes.forEach { (sid, items) -> routing.restoreInbox(sid, items) }
            snapshot.goals.forEach { (sid, goal) -> goalStore.restore(sid, goal) }
            snapshot.runs.map { it.sessionId }.distinct().forEach { publish(it) }
        }
        fixed.forEach { store.saveRun(it); traceState(it, "run/recovered") }
    }
    override fun forget(sessionId: String) {
        synchronized(lock) {
            records.values.removeIf { rec ->
                (rec.sessionId == sessionId).also { if (it) done.remove(rec.runId)?.complete(Unit) }
            }
            queues.remove(sessionId)
            interrupted.remove(sessionId)
            routing.clearHeld(sessionId)
            goalStore.remove(sessionId)
            liveRuns.forget(sessionId)
        }
        inboxes.remove(sessionId)
        store.forgetSession(sessionId)
        publish(sessionId)
    }
    private fun startLocked(runId: RunId, request: TurnRequest, exec: TurnExecutor, handoffId: String? = null) {
        if (request.context.userInitiated) goalStore.bind(request.sessionId, request.context.continuation())
        active[request.sessionId] = runId
        interrupted.remove(request.sessionId)
        records[runId] = records.getValue(runId).copy(state = RunState.RUNNING, startedAt = now(), handoffInputId = handoffId)
        store.saveRun(records.getValue(runId))
        val progress = runProgress(runId, request.sessionId, request.replyId)
        progress.trace.event("run/start") { put("source", request.source.name) }
        val job = scope.launch(progress.trace + com.mine.minechat.core.domain.session.RequestSnapshot(sessionRecorder::snapshot), start = CoroutineStart.LAZY) { progress.execute(request, exec) }
        jobs[runId] = job
        if (handoffId != null) routing.finishHandoff(request.sessionId, started = true)
        liveRuns.start(request.sessionId, runId, request.replyId)
        publish(request.sessionId)
        job.invokeOnCompletion { cause ->
            val state = progress.finalState(cause)
            try {
                finish(request.sessionId, runId, state, progress)
                progress.settleRequiredChild(request, state, cause, ::postSubagentReceipt)
            } finally {
                done.remove(runId)?.complete(Unit)
            }
        }
        job.start()
    }
    private fun runProgress(runId: RunId, sessionId: String, replyId: String?) = RunProgress(
        runId = runId,
        sessionId = sessionId,
        replyAnchor = replyId,
        traceEvent = sessionRecorder::custom,
        lock = lock,
        records = records,
        store = store,
        liveRuns = liveRuns,
        emit = signals::emit,
        receiptsPersisted = {
            if (active[sessionId] == runId) inboxFor(sessionId).finishReceipts(persisted = true)
        },
        publish = { publish(it) },
    )
    private fun finish(sessionId: String, runId: RunId, state: RunState, progress: RunProgress) {
        synchronized(lock) {
            jobs.remove(runId)
            if (!active.remove(sessionId, runId)) return
            // 写入失败保留回执，等待显式继续，避免同一批无限重试。
            val returned = inboxes[sessionId]?.finishReceipts(persisted = false) == true
            val unconfirmed = returned && !(state == RunState.CANCELLED && routing.selectedInput(sessionId, runId) != null)
            if (unconfirmed) routing.hold(sessionId)
            records[runId]?.let { rec ->
                val finalState = if (unconfirmed && state == RunState.COMPLETED) RunState.FAILED else state
                val final = rec.copy(state = finalState, failureCode = progress.failureCode ?: "RECEIPT_NOT_COMMITTED".takeIf { unconfirmed })
                records[runId] = final
                store.saveRun(final)
                progress.emitTerminal(final)
            }
            liveRuns.end(sessionId, runId)
            val exec = executor
            val selected = routing.selectedInput(sessionId, runId)
            if (selected == null) continueLocked(sessionId)
            else if (exec == null || !scope.isActive) {
                routing.finishHandoff(sessionId, started = false)
                publish(sessionId)
            } else {
                val (id, request) = routing.runForInput(sessionId, selected)
                startLocked(id, request, exec, selected.id)
            }
        }
    }
    private fun continueLocked(sessionId: String, userInput: List<ChatMessagePart>? = null) {
        val exec = executor
        val available = exec != null && active[sessionId] == null && !interrupted.containsKey(sessionId) &&
            !routing.isHeld(sessionId) && !routing.reserved(sessionId)
        val next = routing.nextRun(sessionId, available, userInput)
        if (next != null && exec != null) startLocked(next.first, next.second, exec) else publish(sessionId)
    }
    private fun publish(sessionId: String) {
        views.getOrPut(sessionId) { MutableStateFlow(sessionIdView(sessionId)) }.value = sessionIdView(sessionId)
    }
    private fun sessionIdView(id: String): SessionView = routing.view(id, interrupted.containsKey(id))
    private fun now(): Long = System.currentTimeMillis()
}
