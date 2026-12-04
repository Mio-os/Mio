package com.mine.mio.core.kernel

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

internal class KernelRunSignals(scope: CoroutineScope) {
    private val local = MutableSharedFlow<KernelEvent>(extraBufferCapacity = 128)
    private val wire = MutableSharedFlow<KernelEventEnvelope>(extraBufferCapacity = 128)
    private val sequences = ConcurrentHashMap<String, AtomicLong>()
    // 单一有序待发队列：维持严格因果序（Parts -> Ended 绝不超车），并在队尾段内就地合并高频 Parts/LiveStats，
    // 确保 TurnStarted/TurnEnded/TurnFailed/OutputReady 等关键事件永不因缓冲满而丢弃。
    private val queueLock = Any()
    private val pendingEvents = ArrayDeque<KernelEvent>()
    private val drainSignal = Channel<Unit>(Channel.CONFLATED)
    // 低频交付事实单独排队；慢消费不阻塞运行，也不让逐字 delta 淹没已完成正文/成品/终态。
    private val pendingDeliveries = Channel<KernelEvent>(Channel.UNLIMITED)
    private val delivery = MutableSharedFlow<KernelEvent>()
    val events = local.asSharedFlow()
    val wireEvents = wire.asSharedFlow()
    val deliveryEvents = delivery.asSharedFlow()

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            pendingDeliveries.consumeEach { delivery.emit(it) }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            for (ignored in drainSignal) {
                while (true) {
                    val next = synchronized(queueLock) { pendingEvents.removeFirstOrNull() } ?: break
                    local.emit(next)
                    if (wire.subscriptionCount.value > 0) {
                        wire.emit(
                            KernelEventEnvelope(
                                seq = sequences.getOrPut(next.sessionId) { AtomicLong() }.incrementAndGet(),
                                ts = System.currentTimeMillis(),
                                event = next,
                            ),
                        )
                    }
                }
            }
        }
    }

    fun emit(event: KernelEvent) {
        if (event is KernelEvent.OutputReady || event is KernelEvent.TurnStarted ||
            event is KernelEvent.TurnFailed || event is KernelEvent.TurnEnded
        ) {
            pendingDeliveries.trySend(event)
        }
        var needsDrain = false
        synchronized(queueLock) {
            if (pendingEvents.isEmpty() && emitDirectLocked(event)) {
                return
            }
            if (!coalesceInTailLocked(event)) {
                if (isGuaranteedDisplayEvent(event) || pendingEvents.size < MAX_LOSSY_QUEUE) {
                    pendingEvents.addLast(event)
                    needsDrain = true
                }
            } else {
                needsDrain = true
            }
        }
        if (needsDrain) drainSignal.trySend(Unit)
    }

    private fun emitDirectLocked(event: KernelEvent): Boolean {
        if (!local.tryEmit(event)) return false
        if (wire.subscriptionCount.value > 0) {
            wire.tryEmit(
                KernelEventEnvelope(
                    seq = sequences.getOrPut(event.sessionId) { AtomicLong() }.incrementAndGet(),
                    ts = System.currentTimeMillis(),
                    event = event,
                ),
            )
        }
        return true
    }

    // 展示与生命周期关键事件绝不丢弃；纯逐字 delta 与已走无损 deliveryEvents 的 OutputReady 在饱和时允许丢弃防 OOM。
    private fun isGuaranteedDisplayEvent(event: KernelEvent): Boolean = when (event) {
        is KernelEvent.TurnStarted,
        is KernelEvent.TurnEnded,
        is KernelEvent.TurnFailed,
        is KernelEvent.PartsSnapshot,
        is KernelEvent.PartDeltas,
        is KernelEvent.LiveStats,
        -> true
        else -> false
    }

    // 仅在队列尾部同一生命周期段内就地合并高频快照与增量（绝不跨过 TurnStarted/TurnEnded/TurnFailed/OutputReady）。
    private fun coalesceInTailLocked(incoming: KernelEvent): Boolean {
        if (incoming !is KernelEvent.PartsSnapshot &&
            incoming !is KernelEvent.PartDeltas &&
            incoming !is KernelEvent.LiveStats
        ) return false
        for (i in pendingEvents.lastIndex downTo 0) {
            val existing = pendingEvents[i]
            if (existing.sessionId != incoming.sessionId) continue
            if (isLifecycleBarrier(existing)) return false
            if (incoming is KernelEvent.PartDeltas) {
                if (existing is KernelEvent.PartsSnapshot && existing.replyId == incoming.replyId) return false
                if (existing is KernelEvent.PartDeltas && existing.replyId == incoming.replyId) {
                    pendingEvents[i] = existing.copy(
                        deltas = com.mine.mio.core.model.PartDeltaMerge.merge(existing.deltas, incoming.deltas),
                    )
                    return true
                }
            }
            if (incoming is KernelEvent.PartsSnapshot) {
                if (existing is KernelEvent.PartDeltas && existing.replyId == incoming.replyId) return false
                if (existing is KernelEvent.PartsSnapshot && existing.replyId == incoming.replyId) {
                    pendingEvents[i] = incoming
                    return true
                }
            }
            if (incoming is KernelEvent.LiveStats && existing is KernelEvent.LiveStats &&
                existing.replyId == incoming.replyId
            ) {
                pendingEvents[i] = incoming
                return true
            }
        }
        return false
    }

    private fun isLifecycleBarrier(event: KernelEvent): Boolean = when (event) {
        is KernelEvent.TurnStarted,
        is KernelEvent.TurnEnded,
        is KernelEvent.TurnFailed,
        is KernelEvent.OutputReady,
        -> true
        else -> false
    }

    fun forget(sessionId: String) {
        sequences.remove(sessionId)
    }

    private companion object {
        const val MAX_LOSSY_QUEUE = 128
    }
}
