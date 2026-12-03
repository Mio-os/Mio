package com.mine.mio.core.server

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

// 服务端单一权威事件总线（按订阅者隔离的有序队列）：
// - 每个 SSE 客户端独享独立有序队列，彻底消灭 SharedFlow(SUSPEND) 中「单个慢/半开移动连接拖死全服 SSE」；
// - 队列内按 (sessionId, replyId) 在同一生命周期段内就地合并高频 DisplayParts/DisplayStats，
//   生命周期关键事件（Started/Ended/Failed/Terminal/Invalidate/LiveState/Approvals/Permission 等）永不丢弃；
// - 单个僵死订阅者队列超限时仅驱逐该死连接，不影响其他健康客户端。
class ServerEventBus(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Subscriber {
        private val lock = Any()
        private val queue = ArrayDeque<ServerEventEnvelope>()
        private var evicted = false
        val signal = Channel<Unit>(Channel.CONFLATED)

        fun enqueue(envelope: ServerEventEnvelope) {
            var shouldClose = false
            synchronized(lock) {
                if (evicted) return
                if (!coalesceTailLocked(queue, envelope)) {
                    if (queue.size >= MAX_SUBSCRIBER_QUEUE) {
                        evicted = true
                        queue.clear()
                        shouldClose = true
                    } else {
                        queue.addLast(envelope)
                    }
                }
            }
            if (shouldClose) {
                signal.close()
            } else {
                signal.trySend(Unit)
            }
        }

        fun poll(): ServerEventEnvelope? = synchronized(lock) { queue.removeFirstOrNull() }

        fun isEvicted(): Boolean = synchronized(lock) { evicted }

        fun close() {
            synchronized(lock) {
                evicted = true
                queue.clear()
            }
            signal.close()
        }
    }

    private val seq = AtomicLong(0L)
    private val closed = AtomicBoolean(false)
    private val subscribers = CopyOnWriteArrayList<Subscriber>()

    val events: Flow<ServerEventEnvelope> = flow {
        if (closed.get()) return@flow
        val sub = Subscriber()
        subscribers.add(sub)
        try {
            while (true) {
                while (true) {
                    val next = sub.poll() ?: break
                    emit(next)
                }
                if (sub.isEvicted() || closed.get()) break
                val got = sub.signal.receiveCatching()
                if (got.isClosed) {
                    while (true) {
                        val next = sub.poll() ?: break
                        emit(next)
                    }
                    break
                }
            }
        } finally {
            subscribers.remove(sub)
            sub.close()
        }
    }

    fun publish(event: ServerEvent): ServerEventEnvelope {
        val envelope = ServerEventEnvelope(
            seq = seq.incrementAndGet(),
            timestampMs = clock(),
            event = event,
        )
        if (closed.get()) return envelope
        for (sub in subscribers) {
            sub.enqueue(envelope)
        }
        return envelope
    }

    fun invalidate(
        scope: String,
        id: String? = null,
        replyId: String? = null,
        message: com.mine.mio.core.model.ChatMessage? = null,
        versions: List<String>? = null,
    ) {
        publish(ServerEvent.Invalidate(scope = scope, id = id, replyId = replyId, message = message, versions = versions))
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

    // 桥接内核时间线落库通知（用户行真落库、resetAfter 截断、多段 finishSegment / 终态回复提交）进同一单调 seq 流。
    fun bridgeTimeline(timeline: RuntimeTimelineUpdates, scope: CoroutineScope): Job = scope.launch {
        timeline.updates.collect { update ->
            invalidate(
                scope = InvalidateScopes.MESSAGES,
                id = update.sessionId,
                replyId = update.replyId,
                message = update.committedMessage,
                versions = update.slotVersions,
            )
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        val active = subscribers.toList()
        subscribers.clear()
        active.forEach { it.close() }
    }

    private companion object {
        const val MAX_SUBSCRIBER_QUEUE = 2048

        fun coalesceTailLocked(queue: ArrayDeque<ServerEventEnvelope>, incoming: ServerEventEnvelope): Boolean {
            val ev = incoming.event
            if (ev !is ServerEvent.DisplayParts && ev !is ServerEvent.DisplayStats) return false
            val sessionId = if (ev is ServerEvent.DisplayParts) ev.sessionId else (ev as ServerEvent.DisplayStats).sessionId
            val replyId = if (ev is ServerEvent.DisplayParts) ev.replyId else (ev as ServerEvent.DisplayStats).replyId
            for (i in queue.lastIndex downTo 0) {
                val existing = queue[i].event
                if (existing.sessionIdOrNull() != sessionId) continue
                if (existing.isLifecycleBarrier()) return false
                if (ev is ServerEvent.DisplayParts && existing is ServerEvent.DisplayParts && existing.replyId == replyId) {
                    queue[i] = incoming
                    return true
                }
                if (ev is ServerEvent.DisplayStats && existing is ServerEvent.DisplayStats && existing.replyId == replyId) {
                    queue[i] = incoming
                    return true
                }
            }
            return false
        }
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
    is ServerEvent.HookExecuted -> sessionId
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
    is AgentDisplayEvent.HookExecuted -> ServerEvent.HookExecuted(
        sessionId = sessionId,
        hookId = hookId,
        event = event,
        outcome = outcome,
        durationMs = durationMs,
        detail = detail,
        runId = runId,
    )
}

internal fun AgentTerminalEvent.toServerEvent(): ServerEvent = ServerEvent.Terminal(
    sessionId = sessionId,
    runId = runId,
    kind = kind.name,
    replyId = replyId,
    message = message,
)
