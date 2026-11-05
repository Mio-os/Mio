package com.mine.minechat.core.kernel
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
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
    // 会话在飞轮相位单一真相（每会话至多一条；实住 KernelLiveRegistry）。
    private val liveRuns = KernelLiveRegistry()
    // 会话级消息队列（按会话常驻，跨 run 存活）。
    private val inboxes = ConcurrentHashMap<String, com.mine.minechat.core.agent.SessionInbox>()
    // 启动对账发现的「上一轮中断」标记（submit 即清）。
    private val interrupted = ConcurrentHashMap<String, RunId>()
    // 会话级目标（per-session，跨 run 存活）。
    private val goals = ConcurrentHashMap<String, com.mine.minechat.core.model.Goal>()
    private var recovered = false
    // 内核事件流（无订阅者时静默丢弃）。
    private val _events = kotlinx.coroutines.flow.MutableSharedFlow<KernelEvent>(extraBufferCapacity = 128)
    val events: kotlinx.coroutines.flow.SharedFlow<KernelEvent> = _events.asSharedFlow()

    override fun inboxFor(sessionId: String): com.mine.minechat.core.agent.SessionInbox =
        inboxes.getOrPut(sessionId) {
            com.mine.minechat.core.agent.SessionInbox(
                onMutated = { items -> store.saveInbox(sessionId, items) },
            )
        }

    // 该会话的 goal 读写口（工具与续跑共用）。
    override fun goalFor(sessionId: String): com.mine.minechat.core.domain.tool.GoalAccess =
        object : com.mine.minechat.core.domain.tool.GoalAccess {
            override fun get(sid: String): com.mine.minechat.core.model.Goal? = goals[sessionId]

            override fun set(sid: String, goal: com.mine.minechat.core.model.Goal?) {
                if (goal == null) goals.remove(sessionId) else goals[sessionId] = goal
                store.saveGoal(sessionId, goal)
            }
        }

    // 会话生命周期（宿主接线；null = 不可用）。
    var createSessionFn: (suspend (String) -> String?)? = null
    var deleteSessionFn: (suspend (String) -> Unit)? = null
    suspend fun createSession(assistantId: String): String? = createSessionFn?.invoke(assistantId)
    suspend fun deleteSession(sessionId: String) { cancelSession(sessionId); forget(sessionId); deleteSessionFn?.invoke(sessionId) }
    // 数据查询（宿主接线）
    var listAssistantsFn: (suspend () -> List<com.mine.minechat.core.model.Assistant>)? = null
    var listSessionsFn: (suspend (String?) -> List<com.mine.minechat.core.model.ChatSession>)? = null
    var getTimelineFn: (suspend (String) -> List<com.mine.minechat.core.model.ChatMessage>)? = null
    suspend fun listAssistants() = listAssistantsFn?.invoke() ?: emptyList()
    suspend fun listSessions(assistantId: String? = null) = listSessionsFn?.invoke(assistantId) ?: emptyList()
    suspend fun getTimeline(sessionId: String) = getTimelineFn?.invoke(sessionId) ?: emptyList()
    // 会话配置修改口（宿主接线；transform 收原 config，null = 未落库哨兵）——改完正在跑的循环下一步立刻生效
    var updateSessionConfigFn: (suspend (String, (com.mine.minechat.core.model.SessionConfig?) -> com.mine.minechat.core.model.SessionConfig) -> Unit)? = null
    suspend fun updateSessionConfig(sessionId: String, transform: (com.mine.minechat.core.model.SessionConfig?) -> com.mine.minechat.core.model.SessionConfig) { updateSessionConfigFn?.invoke(sessionId, transform) }

    // 唯一提交口：只收数据；执行体在装配期注入（null = 可读失败）。
    override fun submit(request: TurnRequest): RunId {
        val exec = executor ?: error("TurnExecutor not configured — submit(TurnRequest) requires host wiring")
        val runId = RunId(UUID.randomUUID().toString())
        synchronized(lock) {
            interrupted.remove(request.sessionId)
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
        }
        return runId
    }

    override fun cancel(runId: RunId): Boolean {
        synchronized(lock) {
            jobs.remove(runId)?.let {
                it.cancel()
                return true
            }
            // 排队中：直接从队列摘掉
            val sid = records[runId]?.sessionId ?: return false
            val queue = queues[sid] ?: return false
            val removed = queue.removeIf { it.first == runId }
            if (removed) {
                records[runId] = records.getValue(runId).copy(state = RunState.CANCELLED)
                store.saveRun(records.getValue(runId))
                done.remove(runId)?.complete(Unit)
                publish(sid)
            }
            return removed
        }
    }

    override fun cancelSession(sessionId: String): RunId? {
        val running = synchronized(lock) { active[sessionId] }
        return running?.takeIf { cancel(it) }
    }

    override fun observe(sessionId: String): StateFlow<SessionView> =
        views.getOrPut(sessionId) { MutableStateFlow(sessionIdView(sessionId)) }.asStateFlow()

    // 该会话的在飞轮相位（UI 唯一派生源；null = 无在飞）。
    fun liveFor(sessionId: String): StateFlow<KernelLive?> = liveRuns.liveFor(sessionId)

    override suspend fun await(runId: RunId) {
        done[runId]?.await()
    }

    override fun runs(): List<RunRecord> = records.values.toList()
    // 启动对账：把落盘的 run 读回来，未收尾的一律标 INTERRUPTED，不自动续跑（幂等）。
    suspend fun recover() {
        if (recovered) return
        val snapshot = store.load()
        recovered = true
        val fixed = mutableListOf<RunRecord>()
        synchronized(lock) {
            snapshot.runs.forEach { rec ->
                if (records.containsKey(rec.runId)) return@forEach
                val state = when (rec.state) {
                    RunState.RUNNING, RunState.QUEUED -> RunState.INTERRUPTED
                    else -> rec.state
                }
                val restored = rec.copy(state = state)
                records[rec.runId] = restored
                if (state == RunState.INTERRUPTED) {
                    fixed += restored
                    if (active[rec.sessionId] == null) interrupted[rec.sessionId] = rec.runId
                }
            }
            snapshot.inboxes.forEach { (sid, items) -> inboxFor(sid).restore(items) }
            snapshot.goals.forEach { (sid, goal) -> goals[sid] = goal }
            snapshot.runs.map { it.sessionId }.distinct().forEach { publish(it) }
        }
        fixed.forEach { store.saveRun(it) }
    }

    // 会话删除：清掉该会话的运行记录、待送达队列、goal 与在飞相位。
    override fun forget(sessionId: String) {
        synchronized(lock) {
            records.values.removeIf { it.sessionId == sessionId }
            queues.remove(sessionId)
            interrupted.remove(sessionId)
            goals.remove(sessionId)
            liveRuns.forget(sessionId)
        }
        inboxes.remove(sessionId)?.let { /* 队列随会话删除，无需再落 */ }
        store.forgetSession(sessionId)
        publish(sessionId)
    }

    // ---- 内部 ----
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
                exec.execute(request, RunProgress(runId, request.sessionId))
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
            val next = queues[sessionId]?.pollFirst()
            val exec = executor
            if (next != null && exec != null) startLocked(next.first, next.second, exec) else publish(sessionId)
        }
    }

    private fun publish(sessionId: String) {
        views.getOrPut(sessionId) { MutableStateFlow(sessionIdView(sessionId)) }.value = sessionIdView(sessionId)
    }

    private fun sessionIdView(sessionId: String): SessionView {
        val running = active[sessionId]
        val queued = queues[sessionId]?.size ?: 0
        val rec = running?.let { records[it] }
        return SessionView(
            sessionId = sessionId,
            state = when {
                running != null -> SessionState.RUNNING
                queued > 0 -> SessionState.QUEUED
                else -> SessionState.IDLE
            },
            activeRunId = running,
            queued = queued,
            activeTurn = rec?.turn ?: 0,
            activeStep = rec?.step ?: 0,
            activeSource = rec?.source,
            interrupted = running == null && interrupted.containsKey(sessionId),
        )
    }
    // 单 run 的回合/步上报口：内核交给 executor 的 listener——turn/step 永远属于当前在飞 run。
    private inner class RunProgress(
        private val runId: RunId,
        private val sessionId: String,
    ) : com.mine.minechat.core.agent.AgentLoopListener {

        override fun onTurnStart(turn: Int) = report(turn, 0)

        override fun onStepStart(turn: Int, step: Int) = report(turn, step)
        override fun onStepEnd(turn: Int, step: Int) = report(turn, step)
        override fun onTools(turn: Int, step: Int, count: Int) = report(turn, step)
        override fun onResult(messageId: String?) {
            synchronized(lock) {
                records[runId]?.let { records[runId] = it.copy(resultMessageId = messageId) }
            }
        }
        // 流式事件 → SharedFlow
        override fun onTextDelta(text: String) { _events.tryEmit(KernelEvent.TextDelta(sessionId, text)) }
        override fun onThinkingDelta(text: String) { _events.tryEmit(KernelEvent.ThinkingDelta(sessionId, text)) }
        override fun onToolCallStart(name: String, arguments: String) { _events.tryEmit(KernelEvent.ToolCallStarted(sessionId, name, arguments)) }
        override fun onToolCallResult(name: String, isError: Boolean, result: String) { _events.tryEmit(KernelEvent.ToolCallResult(sessionId, name, isError, result)) }
        override fun onPartsSnapshot(parts: List<com.mine.minechat.core.model.ChatMessagePart>) { _events.tryEmit(KernelEvent.PartsSnapshot(sessionId, parts)) }
        override fun onTurnFailed(message: String) { _events.tryEmit(KernelEvent.TurnFailed(sessionId, message)) }
        override fun onNodeStarted(name: String) {
            _events.tryEmit(KernelEvent.NodeStarted(sessionId, name))
            liveRuns.update(sessionId) { it.copy(flowNode = name) } // 节点进度也是内核事实
        }
        override fun onNodeEnded(name: String) { _events.tryEmit(KernelEvent.NodeEnded(sessionId, name)) }
        // ---- 轮相位事实 → 在飞态单一真相 ----
        override fun onFirstToken() = liveRuns.update(sessionId) { it.copy(awaitingFirstToken = false, awaitingRound = false) }
        override fun onRoundAwaiting() = liveRuns.update(sessionId) { it.copy(awaitingRound = true) }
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
    private fun now(): Long = System.currentTimeMillis()
}
