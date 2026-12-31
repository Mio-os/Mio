package com.mine.mio.core.domain.observability

import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowSignal
import com.mine.mio.core.model.observability.FlowSnapshot
import com.mine.mio.core.model.observability.FlowStreamEvent
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch

/**
 * 活体数据流可观测性的只读消费契约（挂载于 `MioApi.system`，本机直连与远端 SSE 同口）。
 */
interface FlowTelemetrySource {
    suspend fun snapshot(sessionId: String? = null): FlowSnapshot
    fun observe(sessionId: String? = null): Flow<FlowStreamEvent>
}

/**
 * 内核外挂式流量探针中心（Flow Tap Hub）：
 * - 不侵入业务主控制流，仅在模块交界枢纽记录 `start -> stream/wait -> ok/deny/error/cancelled`；
 * - 无人订阅时高频 `stream` 脉冲与详情生成走原子门控零开销跳过；
 * - 维护小型活跃流表与 64 槽近期环形快照，保证中途点开观测页立即可见正在运行的模块与连线。
 */
class FlowTelemetryHub(
    private val throttleMs: Long = DEFAULT_THROTTLE_MS,
    private val recentCapacity: Int = DEFAULT_RECENT_CAPACITY,
    private val staleTtlMs: Long = DEFAULT_STALE_TTL_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) : FlowTelemetrySource {

    private val seqGen = AtomicLong(0L)
    private val flowIdGen = AtomicLong(0L)
    private val subscriberCount = AtomicInteger(0)
    private val lock = Any()
    private val activeFlows = LinkedHashMap<String, FlowSignal>()
    private val recentFlows = ArrayDeque<FlowSignal>(recentCapacity)

    private val liveBus = MutableSharedFlow<FlowSignal>(
        replay = 0,
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    fun hasSubscribers(): Boolean = subscriberCount.get() > 0

    val activeSubscribers: Int
        get() = subscriberCount.get()

    /**
     * 打开一条带生命周期的模块间数据流，返回可节流脉冲与幂等闭合的句柄。
     */
    fun begin(
        from: String,
        to: String,
        label: String,
        sessionId: String? = null,
        runId: String? = null,
        subTarget: String? = null,
        bytes: Long? = null,
        count: Long? = null,
        detail: (() -> String?)? = null,
        parentSessionId: String? = null,
        fromPort: String? = null,
        toPort: String? = null,
    ): FlowHandle {
        val now = clockMs()
        val id = "fl-${java.lang.Long.toHexString(flowIdGen.incrementAndGet())}"
        val seq = seqGen.incrementAndGet()
        val safeDetail = if (hasSubscribers()) sanitizeDetail(detail?.invoke()) else null
        val signal = FlowSignal(
            flowId = id,
            seq = seq,
            ts = now,
            sessionId = sessionId?.takeIf { it.isNotBlank() },
            parentSessionId = parentSessionId?.takeIf { it.isNotBlank() },
            runId = runId?.takeIf { it.isNotBlank() },
            from = from,
            to = to,
            fromPort = fromPort?.takeIf { it.isNotBlank() },
            toPort = toPort?.takeIf { it.isNotBlank() },
            subTarget = subTarget?.takeIf { it.isNotBlank() },
            phase = FlowPhase.START,
            label = label,
            bytes = bytes,
            count = count,
            durationMs = 0L,
            detail = safeDetail,
        )
        synchronized(lock) {
            pruneStaleLocked(now)
            activeFlows[id] = signal
        }
        if (hasSubscribers()) {
            liveBus.tryEmit(signal)
        }
        return FlowHandle(
            hub = this,
            flowId = id,
            from = from,
            to = to,
            sessionId = signal.sessionId,
            parentSessionId = signal.parentSessionId,
            runId = signal.runId,
            fromPort = signal.fromPort,
            toPort = signal.toPort,
            subTarget = signal.subTarget,
            defaultLabel = label,
            startedAtMs = now,
        )
    }

    /**
     * 记录一条瞬时单跳传输（如入队接收、单次落库完成），直接入近期快照并在有订阅者时广播。
     */
    fun emitInstant(
        from: String,
        to: String,
        label: String,
        phase: String = FlowPhase.OK,
        sessionId: String? = null,
        runId: String? = null,
        subTarget: String? = null,
        bytes: Long? = null,
        count: Long? = null,
        durationMs: Long? = 0L,
        detail: (() -> String?)? = null,
        parentSessionId: String? = null,
        fromPort: String? = null,
        toPort: String? = null,
    ) {
        val now = clockMs()
        val id = "fl-${java.lang.Long.toHexString(flowIdGen.incrementAndGet())}"
        val seq = seqGen.incrementAndGet()
        val safeDetail = if (hasSubscribers()) sanitizeDetail(detail?.invoke()) else null
        val signal = FlowSignal(
            flowId = id,
            seq = seq,
            ts = now,
            sessionId = sessionId?.takeIf { it.isNotBlank() },
            parentSessionId = parentSessionId?.takeIf { it.isNotBlank() },
            runId = runId?.takeIf { it.isNotBlank() },
            from = from,
            to = to,
            fromPort = fromPort?.takeIf { it.isNotBlank() },
            toPort = toPort?.takeIf { it.isNotBlank() },
            subTarget = subTarget?.takeIf { it.isNotBlank() },
            phase = phase,
            label = label,
            bytes = bytes,
            count = count,
            durationMs = durationMs,
            detail = safeDetail,
        )
        synchronized(lock) {
            pushRecentLocked(signal)
        }
        if (hasSubscribers()) {
            liveBus.tryEmit(signal)
        }
    }

    /**
     * 作用域辅助函数：自动开启流、成功时以 `ok` 闭合、取消时以 `cancelled` 闭合、异常时以 `error` 闭合，绝不泄漏僵尸线。
     */
    inline fun <T> withFlow(
        from: String,
        to: String,
        label: String,
        sessionId: String? = null,
        runId: String? = null,
        subTarget: String? = null,
        noinline detail: (() -> String?)? = null,
        parentSessionId: String? = null,
        fromPort: String? = null,
        toPort: String? = null,
        block: (FlowHandle) -> T,
    ): T {
        val handle = begin(
            from = from,
            to = to,
            label = label,
            sessionId = sessionId,
            runId = runId,
            subTarget = subTarget,
            detail = detail,
            parentSessionId = parentSessionId,
            fromPort = fromPort,
            toPort = toPort,
        )
        return try {
            val result = block(handle)
            handle.finish(FlowPhase.OK)
            result
        } catch (e: CancellationException) {
            handle.finish(FlowPhase.CANCELLED, detail = { "已取消" })
            throw e
        } catch (e: Throwable) {
            handle.finish(FlowPhase.ERROR, detail = { e.message ?: e::class.simpleName })
            throw e
        } finally {
            handle.close()
        }
    }

    override suspend fun snapshot(sessionId: String?): FlowSnapshot = snapshotNow(sessionId)

    fun snapshotNow(sessionId: String? = null): FlowSnapshot {
        val now = clockMs()
        val scope = sessionId?.takeIf { it.isNotBlank() }
        return synchronized(lock) {
            pruneStaleLocked(now)
            val active = activeFlows.values.filter { matchesSession(it, scope) }
            val recent = recentFlows.filter { matchesSession(it, scope) }
            FlowSnapshot(
                topologyVersion = 1,
                serverTimeMs = now,
                activeFlows = active,
                recentFlows = recent,
            )
        }
    }

    override fun observe(sessionId: String?): Flow<FlowStreamEvent> = channelFlow {
        val scope = sessionId?.takeIf { it.isNotBlank() }
        subscriberCount.incrementAndGet()
        try {
            // 先挂订阅再拍快照，按 seq 去重避免首帧与实时流之间漏掉边界事件
            val snapshotMaxSeq = AtomicLong(Long.MAX_VALUE)
            val buffered = ArrayDeque<FlowSignal>()
            val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
                liveBus.collect { sig ->
                    if (!matchesSession(sig, scope)) return@collect
                    val cutoff = snapshotMaxSeq.get()
                    if (cutoff == Long.MAX_VALUE) {
                        synchronized(buffered) { buffered.addLast(sig) }
                    } else if (sig.seq > cutoff) {
                        send(FlowStreamEvent.Signal(sig))
                    }
                }
            }
            val snap = snapshotNow(scope)
            val maxSeq = maxOf(
                snap.activeFlows.maxOfOrNull { it.seq } ?: 0L,
                snap.recentFlows.maxOfOrNull { it.seq } ?: 0L,
            )
            send(FlowStreamEvent.Snapshot(snap))
            snapshotMaxSeq.set(maxSeq)
            val pending = synchronized(buffered) {
                val copy = buffered.toList()
                buffered.clear()
                copy
            }
            for (sig in pending) {
                if (sig.seq > maxSeq) {
                    send(FlowStreamEvent.Signal(sig))
                }
            }
            collectorJob.join()
        } finally {
            subscriberCount.decrementAndGet()
        }
    }

    internal fun onPulse(
        handle: FlowHandle,
        phase: String,
        label: String?,
        bytes: Long?,
        count: Long?,
        detail: (() -> String?)?,
    ) {
        if (handle.isClosed) return
        // 高频 stream 脉冲在无订阅者时零分配直接返回；wait 状态仍更新活跃表以便中途打开可见
        if (phase == FlowPhase.STREAM && !hasSubscribers()) return
        val now = clockMs()
        if (phase == FlowPhase.STREAM && !handle.tryAcquirePulseWindow(now, throttleMs)) {
            return
        }
        val seq = seqGen.incrementAndGet()
        val safeDetail = if (hasSubscribers()) sanitizeDetail(detail?.invoke()) else null
        val signal = FlowSignal(
            flowId = handle.flowId,
            seq = seq,
            ts = now,
            sessionId = handle.sessionId,
            parentSessionId = handle.parentSessionId,
            runId = handle.runId,
            from = handle.from,
            to = handle.to,
            fromPort = handle.fromPort,
            toPort = handle.toPort,
            subTarget = handle.subTarget,
            phase = phase,
            label = label ?: handle.defaultLabel,
            bytes = bytes,
            count = count,
            durationMs = (now - handle.startedAtMs).coerceAtLeast(0L),
            detail = safeDetail,
        )
        synchronized(lock) {
            if (activeFlows.containsKey(handle.flowId)) {
                activeFlows[handle.flowId] = signal
            }
        }
        if (hasSubscribers()) {
            liveBus.tryEmit(signal)
        }
    }

    internal fun onFinish(
        handle: FlowHandle,
        phase: String,
        label: String?,
        bytes: Long?,
        count: Long?,
        detail: (() -> String?)?,
    ) {
        val now = clockMs()
        val seq = seqGen.incrementAndGet()
        val safeDetail = if (hasSubscribers()) sanitizeDetail(detail?.invoke()) else null
        val signal = FlowSignal(
            flowId = handle.flowId,
            seq = seq,
            ts = now,
            sessionId = handle.sessionId,
            parentSessionId = handle.parentSessionId,
            runId = handle.runId,
            from = handle.from,
            to = handle.to,
            fromPort = handle.fromPort,
            toPort = handle.toPort,
            subTarget = handle.subTarget,
            phase = phase,
            label = label ?: handle.defaultLabel,
            bytes = bytes,
            count = count,
            durationMs = (now - handle.startedAtMs).coerceAtLeast(0L),
            detail = safeDetail,
        )
        synchronized(lock) {
            activeFlows.remove(handle.flowId)
            pushRecentLocked(signal)
        }
        if (hasSubscribers()) {
            liveBus.tryEmit(signal)
        }
    }

    private fun pushRecentLocked(signal: FlowSignal) {
        while (recentFlows.size >= recentCapacity) {
            recentFlows.removeFirst()
        }
        recentFlows.addLast(signal)
    }

    private fun pruneStaleLocked(now: Long) {
        if (activeFlows.isEmpty()) return
        val it = activeFlows.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (now - entry.value.ts > staleTtlMs) {
                it.remove()
            }
        }
    }

    private fun matchesSession(signal: FlowSignal, scope: String?): Boolean =
        scope == null || signal.sessionId == scope || signal.parentSessionId == scope

    companion object {
        const val DEFAULT_THROTTLE_MS = 150L
        const val DEFAULT_RECENT_CAPACITY = 256
        const val DEFAULT_STALE_TTL_MS = 300_000L
        private const val MAX_DETAIL_CHARS = 256

        /** 进程默认共享探针中心（未显式注入节点级实例时自动复用）。 */
        val shared: FlowTelemetryHub = FlowTelemetryHub()

        internal fun sanitizeDetail(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val singleLine = raw.trim().replace('\r', ' ').replace('\n', ' ')
            val redacted = singleLine.replace(
                Regex("(sk-[A-Za-z0-9_-]{8,}|Bearer\\s+[A-Za-z0-9._-]{8,})", RegexOption.IGNORE_CASE),
                "[REDACTED]",
            )
            return if (redacted.length > MAX_DETAIL_CHARS) {
                redacted.take(MAX_DETAIL_CHARS) + "…"
            } else {
                redacted
            }
        }
    }
}

/**
 * 单条活跃数据流句柄：支持 150ms 窗口节流脉冲与幂等自动收口。
 */
class FlowHandle internal constructor(
    private val hub: FlowTelemetryHub,
    val flowId: String,
    val from: String,
    val to: String,
    val sessionId: String?,
    val parentSessionId: String?,
    val runId: String?,
    val fromPort: String?,
    val toPort: String?,
    val subTarget: String?,
    val defaultLabel: String,
    val startedAtMs: Long,
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val lastPulseAtMs = AtomicLong(0L)

    val isClosed: Boolean
        get() = closed.get()

    internal fun tryAcquirePulseWindow(now: Long, throttleMs: Long): Boolean {
        while (true) {
            val prev = lastPulseAtMs.get()
            if (prev != 0L && now - prev < throttleMs) return false
            if (lastPulseAtMs.compareAndSet(prev, now)) return true
        }
    }

    fun pulse(
        label: String? = null,
        bytes: Long? = null,
        count: Long? = null,
        phase: String = FlowPhase.STREAM,
        detail: (() -> String?)? = null,
    ) {
        hub.onPulse(this, phase, label, bytes, count, detail)
    }

    fun markWaiting(label: String, detail: (() -> String?)? = null) {
        hub.onPulse(this, FlowPhase.WAIT, label, null, null, detail)
    }

    fun finish(
        phase: String = FlowPhase.OK,
        label: String? = null,
        bytes: Long? = null,
        count: Long? = null,
        detail: (() -> String?)? = null,
    ) {
        if (!closed.compareAndSet(false, true)) return
        hub.onFinish(this, phase, label, bytes, count, detail)
    }

    override fun close() {
        finish(FlowPhase.CANCELLED)
    }
}
