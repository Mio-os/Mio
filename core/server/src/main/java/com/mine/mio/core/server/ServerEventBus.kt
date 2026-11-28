package com.mine.mio.core.server

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

class ServerEventBus(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val seq = AtomicLong(0L)
    private val _events = MutableSharedFlow<ServerEventEnvelope>(extraBufferCapacity = 512)
    val events: SharedFlow<ServerEventEnvelope> = _events.asSharedFlow()

    // 单一有序溢出兜底队列：常态直接同步 tryEmit（零异步延迟）；当下游慢消费导致缓冲满时，
    // 严格按全局 seq 顺序入队并在同段内就地合并高频 DisplayParts/DisplayStats，关键事件永不丢弃。
    private val queueLock = Any()
    private val overflowQueue = ArrayDeque<ServerEventEnvelope>()
    private val drainSignal = Channel<Unit>(Channel.CONFLATED)
    private val drainScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        drainScope.launch(start = CoroutineStart.UNDISPATCHED) {
            for (ignored in drainSignal) {
                while (true) {
                    val next = synchronized(queueLock) { overflowQueue.removeFirstOrNull() } ?: break
                    _events.emit(next)
                }
            }
        }
    }

    fun publish(event: ServerEvent): ServerEventEnvelope {
        val envelope = ServerEventEnvelope(
            seq = seq.incrementAndGet(),
            timestampMs = clock(),
            event = event,
        )
        var needsDrain = false
        synchronized(queueLock) {
            if (overflowQueue.isEmpty() && _events.tryEmit(envelope)) {
                return envelope
            }
            if (!coalesceOverflowLocked(envelope)) {
                overflowQueue.addLast(envelope)
            }
            needsDrain = true
        }
        if (needsDrain) drainSignal.trySend(Unit)
        return envelope
    }

    private fun coalesceOverflowLocked(incoming: ServerEventEnvelope): Boolean {
        val ev = incoming.event
        if (ev !is ServerEvent.DisplayParts && ev !is ServerEvent.DisplayStats) return false
        val sessionId = if (ev is ServerEvent.DisplayParts) ev.sessionId else (ev as ServerEvent.DisplayStats).sessionId
        val replyId = if (ev is ServerEvent.DisplayParts) ev.replyId else (ev as ServerEvent.DisplayStats).replyId
        for (i in overflowQueue.lastIndex downTo 0) {
            val existing = overflowQueue[i].event
            if (existing.sessionIdOrNull() != sessionId) continue
            if (existing.isLifecycleBarrier()) return false
            if (ev is ServerEvent.DisplayParts && existing is ServerEvent.DisplayParts && existing.replyId == replyId) {
                overflowQueue[i] = incoming
                return true
            }
            if (ev is ServerEvent.DisplayStats && existing is ServerEvent.DisplayStats && existing.replyId == replyId) {
                overflowQueue[i] = incoming
                return true
            }
        }
        return false
    }

    fun invalidate(scope: String, id: String? = null, replyId: String? = null) {
        publish(ServerEvent.Invalidate(scope = scope, id = id, replyId = replyId))
    }

    fun bridgePresentation(presentation: AgentPresentation, scope: CoroutineScope): List<Job> = listOf(
        scope.launch {
            presentation.events.collect { display ->
                publish(display.toServerEvent())
            }
        },
        scope.launch {
            presentation.terminalEvents.collect { terminal ->
                publish(terminal.toServerEvent())
            }
        },
    )

    // 桥接内核时间线落库通知（用户行真落库、resetAfter 截断、多段 finishSegment 提交）进同一单调 seq 流。
    fun bridgeTimeline(timeline: RuntimeTimelineUpdates, scope: CoroutineScope): Job = scope.launch {
        timeline.updates.collect { update ->
            invalidate(InvalidateScopes.MESSAGES, update.sessionId, replyId = update.replyId)
        }
    }

    fun close() {
        drainSignal.close()
        drainScope.cancel()
    }
}

private fun ServerEvent.sessionIdOrNull(): String? = when (this) {
    is ServerEvent.DisplayStarted -> sessionId
    is ServerEvent.DisplayEnded -> sessionId
    is ServerEvent.DisplayFailed -> sessionId
    is ServerEvent.DisplayParts -> sessionId
    is ServerEvent.DisplayStats -> sessionId
    is ServerEvent.Terminal -> sessionId
    is ServerEvent.LiveState -> sessionId
    is ServerEvent.Invalidate -> id
    else -> null
}

private fun ServerEvent.isLifecycleBarrier(): Boolean = when (this) {
    is ServerEvent.DisplayStarted,
    is ServerEvent.DisplayEnded,
    is ServerEvent.DisplayFailed,
    is ServerEvent.Terminal,
    is ServerEvent.Invalidate,
    is ServerEvent.SessionSnapshot,
    -> true
    else -> false
}

internal fun AgentDisplayEvent.toServerEvent(): ServerEvent = when (this) {
    is AgentDisplayEvent.Started -> ServerEvent.DisplayStarted(sessionId = sessionId, replyId = replyId)
    is AgentDisplayEvent.Ended -> ServerEvent.DisplayEnded(sessionId = sessionId, replyId = replyId)
    is AgentDisplayEvent.Failed -> ServerEvent.DisplayFailed(sessionId = sessionId, message = message, runId = runId)
    is AgentDisplayEvent.Parts -> ServerEvent.DisplayParts(sessionId = sessionId, replyId = replyId, parts = parts)
    is AgentDisplayEvent.Stats -> ServerEvent.DisplayStats(
        sessionId = sessionId,
        replyId = replyId,
        usage = usage,
        stats = stats,
    )
}

internal fun AgentTerminalEvent.toServerEvent(): ServerEvent = ServerEvent.Terminal(
    sessionId = sessionId,
    runId = runId,
    kind = kind.name,
    replyId = replyId,
    message = message,
)
