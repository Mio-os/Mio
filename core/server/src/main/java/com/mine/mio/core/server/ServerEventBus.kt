package com.mine.mio.core.server

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.PartPatchCodec
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

// 服务端单一权威事件总线（按订阅者隔离的有序队列 + 有界环形回放窗）：
// - 每个 SSE 客户端独享独立有序队列，彻底消灭 SharedFlow(SUSPEND) 中「单个慢/半开移动连接拖死全服 SSE」；
// - 单一 busLock 原子协调 seq、1024 槽环形回放窗与订阅者注册，Last-Event-ID 断点续传零漏帧、零重复，超窗或重启自动发 Invalidate(ALL)；
// - 队列内按 (sessionId, replyId) 在同一生命周期段内就地合并高频 DisplayParts/DisplayPartsDelta/DisplayStats，
//   DisplayPartsDelta 合并严格保持 baseRev -> rev 连续链，关键事件永不丢弃。
class ServerEventBus(
    private val clock: () -> Long = System::currentTimeMillis,
    private val replayCapacity: Int = DEFAULT_REPLAY_CAPACITY,
) {
    private class Subscriber {
        private val lock = Any()
        private val queue = ArrayDeque<ServerEventEnvelope>()
        private var evicted = false
        val signal = Channel<Unit>(Channel.CONFLATED)

        fun seedLocked(envelopes: List<ServerEventEnvelope>) {
            synchronized(lock) {
                if (evicted) return
                for (env in envelopes) {
                    if (!coalesceTailLocked(queue, env)) {
                        if (queue.size >= MAX_SUBSCRIBER_QUEUE) {
                            evicted = true
                            queue.clear()
                            break
                        }
                        queue.addLast(env)
                    }
                }
            }
            if (evicted) signal.close() else if (envelopes.isNotEmpty()) signal.trySend(Unit)
        }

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

    private val busLock = Any()
    private var seq = 0L
    private var closed = false
    private val subscribers = ArrayList<Subscriber>()
    private val replayBuffer = ArrayDeque<ServerEventEnvelope>()
    private val deltaTracker = ServerPartsDeltaTracker()

    val events: Flow<ServerEventEnvelope> = events(afterSeq = null)

    fun events(afterSeq: Long?): Flow<ServerEventEnvelope> = flow {
        val sub = Subscriber()
        val initialSeed: List<ServerEventEnvelope>
        val accepted = synchronized(busLock) {
            if (closed) {
                initialSeed = emptyList()
                false
            } else {
                initialSeed = computeReplaySeedLocked(afterSeq)
                if (initialSeed.isNotEmpty()) sub.seedLocked(initialSeed)
                subscribers.add(sub)
                true
            }
        }
        if (!accepted) return@flow
        try {
            while (true) {
                while (true) {
                    val next = sub.poll() ?: break
                    emit(next)
                }
                if (sub.isEvicted() || isClosed()) break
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
            synchronized(busLock) { subscribers.remove(sub) }
            sub.close()
        }
    }

    fun publish(event: ServerEvent): ServerEventEnvelope {
        val targets: List<Subscriber>
        val envelope: ServerEventEnvelope
        synchronized(busLock) {
            val nextSeq = ++seq
            envelope = ServerEventEnvelope(
                seq = nextSeq,
                timestampMs = clock(),
                event = event,
            )
            if (closed) return envelope
            if (replayCapacity > 0) {
                replayBuffer.addLast(envelope)
                while (replayBuffer.size > replayCapacity) {
                    replayBuffer.removeFirst()
                }
            }
            targets = ArrayList(subscribers)
        }
        for (sub in targets) {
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
        // 仅在指定 replyId 终态提交时释放差量追踪；replyId=null 的非终态消息刷新（如用户行落库/压缩/回执）绝不清空在飞 rev！
        if (scope == InvalidateScopes.MESSAGES && !id.isNullOrBlank() && !replyId.isNullOrBlank()) {
            deltaTracker.clear(id, replyId)
        }
        publish(ServerEvent.Invalidate(scope = scope, id = id, replyId = replyId, message = message, versions = versions))
    }

    internal fun activePartsSnapshot(sessionId: String): ServerPartsDeltaTracker.ActiveSnapshot? =
        deltaTracker.activeSnapshot(sessionId)

    fun bridgePresentation(presentation: AgentPresentation, scope: CoroutineScope): List<Job> = listOf(
        scope.launch {
            presentation.events.collect { display ->
                when (display) {
                    is AgentDisplayEvent.Started -> {
                        deltaTracker.onStarted(display.sessionId, display.replyId)
                        publish(display.toServerEvent())
                    }
                    is AgentDisplayEvent.Parts -> {
                        val delta = deltaTracker.encode(display.sessionId, display.replyId, display.parts)
                        if (delta != null) {
                            publish(delta)
                        } else if (display.replyId.isNullOrBlank()) {
                            publish(display.toServerEvent())
                        }
                    }
                    is AgentDisplayEvent.PartDeltas -> {
                        val delta = deltaTracker.encodeDeltas(display.sessionId, display.replyId, display.deltas)
                        if (delta != null) publish(delta)
                    }
                    is AgentDisplayEvent.Ended -> {
                        deltaTracker.clear(display.sessionId, display.replyId)
                        publish(display.toServerEvent())
                    }
                    is AgentDisplayEvent.Failed -> {
                        deltaTracker.clear(display.sessionId)
                        publish(display.toServerEvent())
                    }
                    else -> publish(display.toServerEvent())
                }
            }
        },
        scope.launch {
            presentation.terminalEvents.collect { terminal ->
                deltaTracker.clear(terminal.sessionId, terminal.replyId)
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
        val active: List<Subscriber>
        synchronized(busLock) {
            if (closed) return
            closed = true
            active = ArrayList(subscribers)
            subscribers.clear()
            replayBuffer.clear()
        }
        deltaTracker.clearAll()
        active.forEach { it.close() }
    }

    private fun isClosed(): Boolean = synchronized(busLock) { closed }

    // 在 busLock 内计算断点续传种子：命中回放窗则精确补发缺口；重启或超窗则下发单条 Invalidate(ALL)。
    private fun computeReplaySeedLocked(afterSeq: Long?): List<ServerEventEnvelope> {
        if (afterSeq == null || afterSeq <= 0L) return emptyList()
        val currentSeq = seq
        if (afterSeq == currentSeq) return emptyList()
        if (afterSeq < currentSeq && replayBuffer.isNotEmpty() && afterSeq >= replayBuffer.first().seq - 1L) {
            val missed = ArrayList<ServerEventEnvelope>()
            for (env in replayBuffer) {
                if (env.seq > afterSeq) missed.add(env)
            }
            return missed
        }
        return listOf(
            ServerEventEnvelope(
                seq = currentSeq,
                timestampMs = clock(),
                event = ServerEvent.Invalidate(InvalidateScopes.ALL),
            ),
        )
    }

    private companion object {
        const val MAX_SUBSCRIBER_QUEUE = 2048
        const val DEFAULT_REPLAY_CAPACITY = 1024

        fun coalesceTailLocked(queue: ArrayDeque<ServerEventEnvelope>, incoming: ServerEventEnvelope): Boolean {
            val ev = incoming.event
            if (ev !is ServerEvent.DisplayParts &&
                ev !is ServerEvent.DisplayPartsDelta &&
                ev !is ServerEvent.DisplayStats
            ) {
                return false
            }
            val sessionId = ev.sessionIdOrNull() ?: return false
            val replyId = ev.replyIdOrNull()
            for (i in queue.lastIndex downTo 0) {
                val existing = queue[i].event
                if (existing.sessionIdOrNull() != sessionId) continue
                if (existing.isLifecycleBarrier()) return false
                when {
                    ev is ServerEvent.DisplayPartsDelta &&
                        existing is ServerEvent.DisplayPartsDelta &&
                        existing.replyId == replyId &&
                        existing.rev == ev.baseRev -> {
                        queue[i] = incoming.copy(
                            event = ServerEvent.DisplayPartsDelta(
                                sessionId = sessionId,
                                replyId = replyId,
                                baseRev = existing.baseRev,
                                rev = ev.rev,
                                ops = PartPatchCodec.merge(existing.ops, ev.ops),
                            ),
                        )
                        return true
                    }
                    ev is ServerEvent.DisplayParts &&
                        existing is ServerEvent.DisplayParts &&
                        existing.replyId == replyId -> {
                        queue[i] = incoming
                        return true
                    }
                    ev is ServerEvent.DisplayStats &&
                        existing is ServerEvent.DisplayStats &&
                        existing.replyId == replyId -> {
                        queue[i] = incoming
                        return true
                    }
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
    is ServerEvent.DisplayPartsDelta -> sessionId
    is ServerEvent.DisplayStats -> sessionId
    is ServerEvent.Terminal -> sessionId
    is ServerEvent.LiveState -> sessionId
    is ServerEvent.HookExecuted -> sessionId
    is ServerEvent.Invalidate -> id
    else -> null
}

private fun ServerEvent.replyIdOrNull(): String? = when (this) {
    is ServerEvent.DisplayParts -> replyId
    is ServerEvent.DisplayPartsDelta -> replyId
    is ServerEvent.DisplayStats -> replyId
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
    is AgentDisplayEvent.PartDeltas -> ServerEvent.DisplayPartsDelta(
        sessionId = sessionId,
        replyId = replyId,
        baseRev = 0L,
        rev = 1L,
        ops = PartPatchCodec.toPatches(deltas),
    )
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
