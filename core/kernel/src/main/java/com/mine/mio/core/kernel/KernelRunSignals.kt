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
    }

    fun emit(event: KernelEvent) {
        if (event is KernelEvent.OutputReady || event is KernelEvent.TurnStarted ||
            event is KernelEvent.TurnFailed || event is KernelEvent.TurnEnded) pendingDeliveries.trySend(event)
        local.tryEmit(event)
        wire.tryEmit(KernelEventEnvelope(
            seq = sequences.getOrPut(event.sessionId) { AtomicLong() }.incrementAndGet(),
            ts = System.currentTimeMillis(),
            event = event,
        ))
    }

    fun forget(sessionId: String) {
        sequences.remove(sessionId)
    }
}
