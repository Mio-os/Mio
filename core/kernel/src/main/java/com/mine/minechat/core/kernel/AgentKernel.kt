package com.mine.minechat.core.kernel
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
// 内核实现：会话级串行 + 跨会话并行的调度壳——发 RunId / 同会话 FIFO 排队 / 两态取消 / 维护 SessionView。
// 不执行代码：请求是 TurnRequest 数据，执行体 = 装配期注入的 executor；状态迁移 synchronized(lock)。
class AgentKernel(
    private val scope: CoroutineScope,
    // 运行记录 + inbox 落盘；默认 no-op（测试 / 无持久化装配）。
    private val store: KernelStore = KernelStore.Noop,
    nowMs: () -> Long = System::currentTimeMillis,
) : KernelApi {

    // 宿主装配期注入；null = submit 不可用（可读错误）。
    var executor: TurnExecutor? = null

    private val lock = Any()
    private val views = ConcurrentHashMap<String, MutableStateFlow<SessionView>>()
    private val records = ConcurrentHashMap<RunId, RunRecord>()
    private val queues = ConcurrentHashMap<String, ArrayDeque<Pair<RunId, TurnRequest>>>()
    private val active = ConcurrentHashMap<String, RunId>()
    private val jobs = ConcurrentHashMap<RunId, Job>()
    private val done = ConcurrentHashMap<RunId, CompletableDeferred<Unit>>()
    private val liveRuns = KernelLiveRegistry()
    // 单队列路由（busy Send → inbox；收口驱动续跑；cancel 摘 inbox 项）——三法全在 lock 内调用。
    private val routing = KernelTurnRouting(records, done, active, queues, ::inboxFor, store, ::now, ::publish)
    // 会话级消息队列（按会话常驻，跨 run 存活）。
    private val inboxes = ConcurrentHashMap<String, com.mine.minechat.core.agent.SessionInbox>()
    private val interrupted = ConcurrentHashMap<String, RunId>()
    private val goalStore = KernelGoalStore(store, scope, nowMs)
    private var recovered = false
    private val _events = kotlinx.coroutines.flow.MutableSharedFlow<KernelEvent>(extraBufferCapacity = 128)
    val events: kotlinx.coroutines.flow.SharedFlow<KernelEvent> = _events.asSharedFlow()
    // 信封事件流（#81 T10.1）：seq 每会话单调（emit 时盖章）；第二消费者（外部面/传输层）订阅口，UI 主路径不受影响。
    private val _wireEvents = kotlinx.coroutines.flow.MutableSharedFlow<KernelEventEnvelope>(extraBufferCapacity = 128)
    val wireEvents: kotlinx.coroutines.flow.SharedFlow<KernelEventEnvelope> = _wireEvents.asSharedFlow()
    private val seqs = ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>()

    override fun inboxFor(sessionId: String): com.mine.minechat.core.agent.SessionInbox =
        inboxes.getOrPut(sessionId) {
            com.mine.minechat.core.agent.SessionInbox(
                onMutated = { items -> store.saveInbox(sessionId, items) },
            )
        }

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
    var updateSessionConfigFn: (suspend (String, (com.mine.minechat.core.model.SessionConfig?) -> com.mine.minechat.core.model.SessionConfig) -> Unit)? by hostPorts::updateSessionConfigFn
    suspend fun updateSessionConfig(sessionId: String, transform: (com.mine.minechat.core.model.SessionConfig?) -> com.mine.minechat.core.model.SessionConfig) = hostPorts.updateSessionConfig(sessionId, transform)

    private val reconfiguring = mutableSetOf<String>()

    override fun submit(request: TurnRequest): RunId {
        val exec = executor ?: error("TurnExecutor not configured — submit(TurnRequest) requires host wiring")
        synchronized(lock) {
            check(request.sessionId !in reconfiguring) { "正在切换工作区，请稍后重试。" }
            interrupted.remove(request.sessionId)
            routing.release(request.sessionId) // 用户再动作 = 显式继续（解除 C1 挂起位）
            // busy 会话的 Send 不占内核队列：改入会话 inbox（驱动器收口即续跑按 FIFO 消费——单队列
            // 语义，双队列交接竞态根除；UI 姿态 Send 除外，见 KernelTurnRouting）。
            if (request is TurnRequest.Send && request.persistedUserId == null && request.workspaceBindingId == null &&
                routing.busy(request.sessionId)
            ) {
                return routing.routeBusySend(request)
            }
            val runId = RunId(UUID.randomUUID().toString())
            records[runId] = RunRecord(runId, request.sessionId, request.source, RunState.QUEUED, now())
            store.saveRun(records.getValue(runId))
            done[runId] = CompletableDeferred()
            val running = active[request.sessionId]
            if (running != null) {
                queues.getOrPut(request.sessionId) { ArrayDeque() }.add(runId to request)
                publish(request.sessionId)
            } else {
                startLocked(runId, request, exec)
            }
            return runId
        }
    }

    fun submitWorkspaceEvent(request: TurnRequest.Send): Boolean = synchronized(lock) {
        if (request.sessionId in reconfiguring) false else { submit(request); true }
    }

    override fun cancel(runId: RunId): Boolean {
        synchronized(lock) {
            val rec = records[runId]
            jobs.remove(runId)?.let {
                it.cancel()
                goalStore.disarmIfGoalRun(rec)
                return true
            }
            // busy 路由的 inbox 排队项：按排队号从会话队列摘除（2026-11-13 单队列路由）
            if (routing.cancelInboxQueued(runId)) {
                goalStore.disarmIfGoalRun(rec)
                return true
            }
            // 排队中：直接从队列摘掉
            val sid = rec?.sessionId ?: return false
            val queue = queues[sid] ?: return false
            val removed = queue.removeIf { it.first == runId }
            if (removed) {
                records[runId] = records.getValue(runId).copy(state = RunState.CANCELLED)
                store.saveRun(records.getValue(runId))
                done.remove(runId)?.complete(Unit)
                goalStore.disarmIfGoalRun(records[runId])
                publish(sid)
            }
            return removed
        }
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
            runs.forEach { await(it) }
            change()
        } finally {
            synchronized(lock) { reconfiguring.removeAll(ids) }
        }
    }

    // 用户停止（C1，ZCode held）：取消在飞 + 挂起待发队列自动续跑（排队项保留在档，submit 自动解除）。
    // 程序化取消（agent_interrupt / 删除前取消）不走这里：模型管理自己的子代理 / 删完即 forget。
    fun cancelSessionAndHold(sessionId: String): RunId? {
        routing.hold(sessionId)
        return cancelSession(sessionId)
    }

    override fun observe(sessionId: String): StateFlow<SessionView> =
        views.getOrPut(sessionId) { MutableStateFlow(sessionIdView(sessionId)) }.asStateFlow()

    // 该会话的快照（#81 T10.3）：状态视图 + 在飞相位 + 时间线一次拿全（时间线经宿主接线；未接线 = 空）。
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

    // 启动对账：落盘 run 读回来，未收尾一律标 INTERRUPTED，不自动续跑（幂等）。
    suspend fun recover() {
        if (recovered) return
        val snapshot = store.load()
        recovered = true
        val fixed = mutableListOf<RunRecord>()
        synchronized(lock) {
            snapshot.runs.forEach { rec ->
                if (records.containsKey(rec.runId)) return@forEach
                val state = if (rec.state == RunState.RUNNING || rec.state == RunState.QUEUED) RunState.INTERRUPTED else rec.state
                val restored = rec.copy(state = state)
                records[rec.runId] = restored
                if (state == RunState.INTERRUPTED) {
                    fixed += restored
                    if (active[rec.sessionId] == null) interrupted[rec.sessionId] = rec.runId
                }
            }
            snapshot.inboxes.forEach { (sid, items) -> inboxFor(sid).restore(items) }
            snapshot.goals.forEach { (sid, goal) -> goalStore.restore(sid, goal) }
            snapshot.runs.map { it.sessionId }.distinct().forEach { publish(it) }
        }
        fixed.forEach { store.saveRun(it) }
    }

    override fun forget(sessionId: String) {
        synchronized(lock) {
            records.values.removeIf { it.sessionId == sessionId }
            queues.remove(sessionId)
            interrupted.remove(sessionId)
            routing.clearHeld(sessionId)
            goalStore.remove(sessionId)
            liveRuns.forget(sessionId)
        }
        inboxes.remove(sessionId)?.let { /* 队列随会话删除，无需再落 */ }
        store.forgetSession(sessionId)
        publish(sessionId)
    }

    // 必须在 lock 内调用；负责登记在飞 + 起协程。
    private fun startLocked(runId: RunId, request: TurnRequest, exec: TurnExecutor) {
        active[request.sessionId] = runId
        interrupted.remove(request.sessionId)
        records[runId] = records.getValue(runId).copy(state = RunState.RUNNING, startedAt = now())
        store.saveRun(records.getValue(runId))
        // 在飞轮相位真相在此建（带 UI 气泡锚）
        liveRuns.start(request.sessionId, runId, request.replyId)
        publish(request.sessionId)
        val job = scope.launch {
            var state = RunState.COMPLETED
            try {
                exec.execute(request, runProgress(runId, request.sessionId))
            } catch (e: CancellationException) {
                state = RunState.CANCELLED
                throw e
            } catch (t: Throwable) {
                state = RunState.FAILED
            } finally {
                finish(request.sessionId, runId, state)
            }
        }
        jobs[runId] = job
    }

    private fun runProgress(runId: RunId, sessionId: String) = RunProgress(
        runId = runId,
        sessionId = sessionId,
        lock = lock,
        records = records,
        store = store,
        liveRuns = liveRuns,
        emit = { e ->
            _events.tryEmit(e)
            // 信封盖章（T10.1）：seq 每会话单调 + ts；与原始事件同一 emit 点，双流同源。
            _wireEvents.tryEmit(
                KernelEventEnvelope(
                    seq = seqs.getOrPut(e.sessionId) { java.util.concurrent.atomic.AtomicLong() }.incrementAndGet(),
                    ts = System.currentTimeMillis(),
                    event = e,
                ),
            )
        },
        publish = { publish(it) },
    )

    private fun finish(sessionId: String, runId: RunId, state: RunState) {
        synchronized(lock) {
            jobs.remove(runId)
            done.remove(runId)?.complete(Unit)
            if (active[sessionId] == runId) active.remove(sessionId)
            // 在飞轮相位随 run 终局清（只清自己那条）
            liveRuns.end(sessionId, runId)
            records[runId]?.let { rec ->
                // 取消时 finally 可能晚于 cancel() 的记录更新，保留 CANCELLED
                if (rec.state != RunState.CANCELLED) records[runId] = rec.copy(state = state)
            }
            records[runId]?.let { store.saveRun(it) }
            // 驱动器续跑（DSH kick 语义）：收口时 inbox 还有待发 ⇒ 号不释放，同锁取一条开下一轮（立即档优先）；
            // 内核队列（Regenerate 等）只在 inbox 空后才轮到。C1：挂起位（用户停止，ZCode held）⇒ 两条续跑通道全关。
            val held = routing.isHeld(sessionId)
            val exec = executor
            val inboxNext = if (exec != null && !held) routing.takeInboxNext(sessionId) else null
            if (inboxNext != null && exec != null) {
                startLocked(inboxNext.first, inboxNext.second, exec)
                return
            }
            val next = if (!held) queues[sessionId]?.pollFirst() else null
            if (next != null && exec != null) startLocked(next.first, next.second, exec) else publish(sessionId)
        }
    }

    private fun publish(sessionId: String) {
        views.getOrPut(sessionId) { MutableStateFlow(sessionIdView(sessionId)) }.value = sessionIdView(sessionId)
    }

    private fun sessionIdView(id: String): SessionView = routing.view(id, interrupted.containsKey(id))
    private fun now(): Long = System.currentTimeMillis()
}
