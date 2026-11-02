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
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 内核实现（P1·T1.2）：**会话级串行 + 跨会话并行**的调度壳。
 *
 * 它只做四件事，别的一概不管：
 * 1. 给每次提交发 [RunId]；
 * 2. 同会话排队（先进先出，不合并、不拒绝），跨会话直接并行；
 * 3. 取消（在飞 / 排队两种都算）；
 * 4. 维护 [SessionView] 快照给 UI。
 *
 * **不认识**业务端口：循环由 [LoopFactory] 造（聊天侧注入真端口，测试注入假端口）。
 * 线程模型：状态迁移用 `synchronized(lock)` 串行化；执行跑在注入的 [scope] 上（非 Main）。
 */
class AgentKernel<I>(
    private val scope: CoroutineScope,
    private val loops: LoopFactory<I>,
) : KernelApi<I> {

    private val lock = Any()
    private val views = ConcurrentHashMap<String, MutableStateFlow<SessionView>>()
    private val records = ConcurrentHashMap<RunId, RunRecord>()
    private val queues = ConcurrentHashMap<String, ArrayDeque<Pair<RunId, RunRequest<I>>>>()
    private val active = ConcurrentHashMap<String, RunId>()
    private val jobs = ConcurrentHashMap<RunId, Job>()
    private val done = ConcurrentHashMap<RunId, CompletableDeferred<Unit>>()
    /** 甲-1：会话级消息队列（按会话常驻，跨 run 存活）。 */
    private val inboxes = ConcurrentHashMap<String, com.mine.minechat.core.agent.SessionInbox>()

    override fun inboxFor(sessionId: String): com.mine.minechat.core.agent.SessionInbox =
        inboxes.getOrPut(sessionId) { com.mine.minechat.core.agent.SessionInbox() }

    override fun submit(request: RunRequest<I>): RunId {
        val runId = RunId(UUID.randomUUID().toString())
        synchronized(lock) {
            records[runId] = RunRecord(runId, request.sessionId, request.source, RunState.QUEUED, now())
            done[runId] = CompletableDeferred()
            val running = active[request.sessionId]
            if (running != null) {
                queues.getOrPut(request.sessionId) { ArrayDeque() }.add(runId to request)
                publish(request.sessionId)
            } else {
                startLocked(runId, request)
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

    override suspend fun await(runId: RunId) {
        done[runId]?.await()
    }

    override fun runs(): List<RunRecord> = records.values.toList()

    // ---- 内部 ----

    /** 必须在 lock 内调用；负责登记在飞 + 起协程。 */
    private fun startLocked(runId: RunId, request: RunRequest<I>) {
        active[request.sessionId] = runId
        records[runId] = records.getValue(runId).copy(state = RunState.RUNNING, startedAt = now())
        publish(request.sessionId)
        val job = scope.launch {
            var state = RunState.COMPLETED
            try {
                loops.create(request, RunProgress(runId, request.sessionId)).run(request.input)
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
            records[runId]?.let { rec ->
                // 取消时 finally 可能晚于 cancel() 的记录更新，保留 CANCELLED
                if (rec.state != RunState.CANCELLED) records[runId] = rec.copy(state = state)
            }
            val next = queues[sessionId]?.pollFirst()
            if (next != null) startLocked(next.first, next.second) else publish(sessionId)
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
        )
    }

    /**
     * 单 run 的回合/步上报口（T1.5）：由内核交给 `LoopFactory` → 工厂接到 `AgentLoop.listener`；
     * 状态迁移与 `SessionView` 发布共用同一把锁，保证「观察到的 turn/step 永远属于当前在飞 run」。
     */
    private inner class RunProgress(
        private val runId: RunId,
        private val sessionId: String,
    ) : com.mine.minechat.core.agent.AgentLoopListener {

        override fun onTurnStart(turn: Int) = report(turn, 0)

        override fun onStepStart(turn: Int, step: Int) = report(turn, step)

        override fun onStepEnd(turn: Int, step: Int) = report(turn, step)

        override fun onTools(turn: Int, step: Int, count: Int) = report(turn, step)

        private fun report(turn: Int, step: Int) {
            synchronized(lock) {
                val rec = records[runId] ?: return
                // 已取消/已结束的迟到上报不得覆盖新状态
                if (rec.state != RunState.RUNNING) return
                records[runId] = rec.copy(turn = turn, step = step)
                publish(sessionId)
            }
        }
    }

    private fun now(): Long = System.currentTimeMillis()
}
