package com.mine.mio.core.kernel

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

internal class KernelRunSignals {
    private val local = MutableSharedFlow<KernelEvent>(extraBufferCapacity = 128)
    private val wire = MutableSharedFlow<KernelEventEnvelope>(extraBufferCapacity = 128)
    private val sequences = ConcurrentHashMap<String, AtomicLong>()
    val events = local.asSharedFlow()
    val wireEvents = wire.asSharedFlow()

    fun emit(event: KernelEvent) {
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
