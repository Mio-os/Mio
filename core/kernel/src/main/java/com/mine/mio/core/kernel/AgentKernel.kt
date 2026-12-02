package com.mine.mio.core.kernel

import com.mine.mio.core.agent.SessionInbox
import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.session.SubagentSettlement
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.Goal
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive

class AgentKernel(
    internal val scope: CoroutineScope,
    internal val store: KernelStore = KernelStore.Noop,
    internal val nowMs: () -> Long = System::currentTimeMillis,
) : KernelApi {

    var sessionRecorder: com.mine.mio.core.session.SessionRecorder = com.mine.mio.core.session.SessionRecorder.Noop
    var executor: TurnExecutor? = null
    // 会话彻底空闲沉降回调（P2-5：主运行与必需/级联子代理全部结束且队列为空时触发 turn.settled 钩子）。
    var onSessionSettled: (suspend (sessionId: String, lastRunId: RunId, state: RunState) -> Unit)? = null

    internal val lock = Any()
    internal val slots = ConcurrentHashMap<String, SessionSlot>()
    internal val views = ConcurrentHashMap<String, MutableStateFlow<SessionView>>()
    internal val records = ConcurrentHashMap<RunId, RunRecord>()
    internal val jobs = ConcurrentHashMap<RunId, Job>()
    internal val done = ConcurrentHashMap<RunId, CompletableDeferred<Unit>>()
    internal val inboxes = ConcurrentHashMap<String, SessionInbox>()
    // 父会话 -> 需随父停机/取消级联停止的活跃子会话集合（detach=true 的子代理不入表）。
    internal val activeChildrenByParent = ConcurrentHashMap<String, MutableSet<String>>()
    internal val childParentBinding = ConcurrentHashMap<String, String>()
    internal val liveRuns = KernelLiveRegistry()
    internal val routing = KernelTurnRouting(slots, records, done, inboxes, ::inboxFor, store, nowMs, ::publish, { record, type -> traceState(record, type) })
    internal val goalStore = KernelGoalStore(store, scope, nowMs)
    private val recovery = KernelRecovery(scope) { restoreSnapshot(store.load()) }
    internal val signals = KernelRunSignals(scope)
    val events = signals.events
    val wireEvents = signals.wireEvents
    val deliveryEvents = signals.deliveryEvents

    // 后台任务已完成的成品与运行内正文共用有序交付队列；原 run 收口不妨碍后台成品抵达。
    fun publishOutput(event: KernelEvent.OutputReady) = signals.emit(event)

    override fun inboxFor(sessionId: String): SessionInbox =
        inboxes.getOrPut(sessionId) { SessionInbox { items -> store.saveInbox(sessionId, items) } }

    override fun goalFor(sessionId: String): com.mine.mio.core.domain.tool.GoalAccess = goalStore.access(sessionId)
    fun observeGoal(sessionId: String): StateFlow<Goal?> = goalStore.observe(sessionId)

    internal val hostPorts = KernelHostPorts(cancelAndForget = { sid -> cancelSession(sid); forget(sid) })

    // 宿主一次性原子挂载会话/查询端口、执行体与记录器，替代零散可变 var 补丁。
    fun attachHost(
        config: KernelHostConfig,
        executor: TurnExecutor? = this.executor,
        sessionRecorder: com.mine.mio.core.session.SessionRecorder = this.sessionRecorder,
    ) {
        hostPorts.attach(config)
        this.executor = executor
        this.sessionRecorder = sessionRecorder
    }

    suspend fun createSession(assistantId: String): String? = hostPorts.createSession(assistantId)
    suspend fun deleteSession(sessionId: String) = hostPorts.deleteSession(sessionId)
    suspend fun listAssistants() = hostPorts.listAssistants()
    suspend fun listSessions(assistantId: String? = null) = hostPorts.listSessions(assistantId)
    suspend fun getTimeline(sessionId: String) = hostPorts.getTimeline(sessionId)

    override suspend fun runInteractive(sessionId: String, token: String, prepare: suspend () -> TurnRequest?): InteractiveResult =
        executeInteractive(sessionId, token, prepare)

    override fun submit(request: TurnRequest): RunId = submit(request, null)

    fun submit(request: TurnRequest, reservedRun: RunId?): RunId = synchronized(lock) {
        if (reservedRun != null && records.containsKey(reservedRun)) return@synchronized reservedRun
        val exec = checkNotNull(executor) { "TurnExecutor not configured" }
        val sid = request.sessionId
        val s = routing.slot(sid)
        check(!s.isSuspended) { "正在切换工作区，请稍后重试。" }
        check(!s.isDestroyed) { "会话已删除。" }
        val wasCrashRecovered = s.mode == SessionMode.STOPPED && s.stopReason == StopReason.CRASH_RECOVERED
        val (ownedSlot, resumedStop) = routing.admit(request)
        val resuming = resumedStop || wasCrashRecovered
        val defer = s.isReserved || s.isHardStopped
        if (request is TurnRequest.Send && request.persistedUserId == null &&
            (defer || routing.busy(sid, includeQueued = !ownedSlot))
        ) return@synchronized routing.routeBusySend(request, reservedRun)
        val runId = routing.registerQueued(sid, request.source, reservedRun)
        if (s.activeRunId != null || defer) {
            s.deferredNonSend.add(runId to request)
            publish(sid)
        } else startLocked(runId, if (resuming) routing.prepareResume(request) else request, exec)
        runId
    }

    override fun tryStartIfIdle(request: TurnRequest): RunId? = synchronized(lock) {
        val s = routing.slot(request.sessionId)
        if (!s.canAutoDrain || s.deferredNonSend.isNotEmpty()) null else submit(request)
    }

    suspend fun enqueueUserInput(sessionId: String, parts: List<ChatMessagePart>): Boolean {
        if (parts.isEmpty()) return false
        recovery.admitInput { synchronized(lock) { continueLocked(sessionId, parts) } }
        return true
    }

    fun postSubagentReceipt(event: AgentEvent, executionId: String) = synchronized(lock) {
        val sid = event.sessionId
        if (slots[sid]?.isDestroyed == true) return@synchronized
        inboxFor(sid).offerReceipt(SubagentSettlement.receiptId(event.jobId, executionId), listOf(ChatMessagePart.Text(event.text)), event.context)
        continueLocked(sid)
    }

    fun reserveUserSend(sessionId: String, token: String): Boolean = synchronized(lock) {
        routing.slot(sessionId).beginPreparing(token).also { if (it) publish(sessionId) }
    }

    fun submitReservedSend(request: TurnRequest, token: String): RunId? = synchronized(lock) {
        if (request.replyId == token && routing.slot(request.sessionId).ownsPreparing(token)) submit(request) else null
    }

    fun isSendHeld(sessionId: String): Boolean = synchronized(lock) { slots[sessionId]?.isHardStopped == true }

    suspend fun awaitSendingSlot(sessionId: String, token: String): Boolean {
        synchronized(lock) { slots[sessionId]?.activeRunId?.let { done[it] } }?.await()
        return synchronized(lock) { slots[sessionId]?.ownsPreparing(token) == true }
    }

    fun releaseUserSend(sessionId: String, token: String) = synchronized(lock) {
        val s = slots[sessionId] ?: return@synchronized
        if (s.abortPreparing(token)) continueLocked(sessionId) else publish(sessionId)
    }

    fun submitWorkspaceEvent(request: TurnRequest.Send): Boolean = synchronized(lock) {
        val s = routing.slot(request.sessionId)
        if (s.isSuspended || s.isDestroyed) false else { submit(request); true }
    }

    override fun cancel(runId: RunId): Boolean = synchronized(lock) {
        val job = jobs.remove(runId)
        if (job != null) job.cancel() else if (!routing.cancelQueued(runId)) return false
        goalStore.disarmIfGoalRun(records[runId])
        true
    }

    override fun interruptAndRunPending(sessionId: String, expectedRunId: RunId, pendingId: String): Boolean = synchronized(lock) {
        val job = jobs[expectedRunId] ?: return false
        val s = slots[sessionId] ?: return false
        if (s.activeRunId != expectedRunId || job.isCompleted || job.isCancelled ||
            executor == null || !scope.isActive || s.isSuspended || s.isDestroyed) return false
        if (!routing.reserveHandoff(sessionId, expectedRunId, pendingId)) return false
        publish(sessionId)
        cancel(expectedRunId)
        true
    }

    fun stopAndSendPending(sessionId: String, expectedRunId: RunId, pendingId: String): Boolean =
        interruptAndRunPending(sessionId, expectedRunId, pendingId)

    override fun cancelSession(sessionId: String): RunId? = synchronized(lock) {
        cancelSessionLocked(sessionId, mutableSetOf())
    }

    override fun stopSession(sessionId: String): RunId? = synchronized(lock) {
        stopSessionLocked(sessionId, mutableSetOf())
    }

    private fun cancelSessionLocked(sessionId: String, visited: MutableSet<String>): RunId? {
        if (!visited.add(sessionId)) return null
        val cancelled = slots[sessionId]?.activeRunId?.takeIf { cancel(it) }
        val children = activeChildrenByParent[sessionId]?.toList().orEmpty()
        children.forEach { childId -> cancelSessionLocked(childId, visited) }
        return cancelled
    }

    private fun stopSessionLocked(sessionId: String, visited: MutableSet<String>): RunId? {
        if (!visited.add(sessionId)) return null
        val s = routing.slot(sessionId)
        s.onUserStop { routing.finishHandoff(sessionId, it, started = false) }
        publish(sessionId)
        val stopped = s.activeRunId?.takeIf { cancel(it) }
        val children = activeChildrenByParent[sessionId]?.toList().orEmpty()
        children.forEach { childId -> stopSessionLocked(childId, visited) }
        return stopped
    }

    override fun resumeSession(sessionId: String) = synchronized(lock) {
        if (slots[sessionId]?.resume() == true) continueLocked(sessionId)
    }

    override suspend fun withSessionSuspended(
        sessionIds: Set<String>,
        staleBindingFilter: ((String) -> String?)?,
        block: suspend () -> Unit,
    ) = runSuspended(sessionIds, staleBindingFilter, block)

    override suspend fun destroySessions(sessionIds: Set<String>, afterStopped: suspend () -> Unit) {
        if (sessionIds.isEmpty()) return
        withSessionSuspended(sessionIds) {
            afterStopped()
            synchronized(lock) { sessionIds.forEach(::purgeSessionLocked) }
        }
    }

    override fun observe(sessionId: String): StateFlow<SessionView> =
        views.getOrPut(sessionId) { MutableStateFlow(routing.view(sessionId)) }.asStateFlow()

    suspend fun snapshot(sessionId: String): SessionSnapshot = SessionSnapshot(
        view = observe(sessionId).value,
        live = liveRuns.liveFor(sessionId).value,
        timeline = hostPorts.getTimeline(sessionId),
    )

    fun liveFor(sessionId: String): StateFlow<KernelLive?> = liveRuns.liveFor(sessionId)
    override suspend fun await(runId: RunId) { done[runId]?.await() }
    override fun runs(): List<RunRecord> = records.values.toList()
    override fun getRun(runId: RunId) = records[runId]
    suspend fun recover() = recovery.await()
    override fun forget(sessionId: String) = synchronized(lock) { purgeSessionLocked(sessionId) }

    internal fun publish(sessionId: String) {
        views[sessionId]?.value = routing.view(sessionId)
    }
}
