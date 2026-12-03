package com.mine.mio.core.server

import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.SessionSnapshotDto
import com.mine.mio.core.server.routes.toDto
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 单一权威事件流的会话实时桥（对齐 OpenCode Bus + Pi AgentSession 统一事件模型）：
// 按被观察会话把 running/live/goal、approvals/questions、permission、pending queue、todos
// 统一桥接到单一 ServerEventBus（GET /api/v1/events），并同步返回 SessionSnapshotDto 供首帧与重连原子对账。
internal class SessionLiveBridge(
    private val services: MioServerServices,
    private val eventBus: ServerEventBus,
    private val scope: CoroutineScope,
) {
    private class Entry(
        val sessionId: String,
        val interaction: InteractionClient?,
        val jobs: List<Job>,
        val refs: AtomicInteger = AtomicInteger(1),
        var releaseJob: Job? = null,
    )

    private val mutex = Mutex()
    private val entries = ConcurrentHashMap<String, Entry>()
    private val activeSseClients = AtomicInteger(0)
    private var orphanSweepJob: Job? = null

    fun onSseClientConnected() {
        activeSseClients.incrementAndGet()
        scope.launch {
            mutex.withLock {
                orphanSweepJob?.cancel()
                orphanSweepJob = null
            }
        }
    }

    fun onSseClientDisconnected() {
        val remaining = activeSseClients.decrementAndGet().coerceAtLeast(0)
        if (remaining > 0) return
        scope.launch {
            mutex.withLock {
                if (activeSseClients.get() > 0) return@withLock
                orphanSweepJob?.cancel()
                orphanSweepJob = scope.launch {
                    delay(ORPHAN_SWEEP_DELAY_MS)
                    if (activeSseClients.get() == 0) {
                        clearAll()
                    }
                }
            }
        }
    }

    suspend fun watch(sessionId: String): SessionSnapshotDto {
        ensureWatched(sessionId, incrementRef = true)
        return snapshot(sessionId)
    }

    suspend fun ensureWatched(sessionId: String, incrementRef: Boolean = false) {
        if (sessionId.isBlank()) return
        mutex.withLock {
            val existing = entries[sessionId]
            if (existing != null) {
                existing.releaseJob?.cancel()
                existing.releaseJob = null
                if (incrementRef) existing.refs.incrementAndGet()
                return
            }
            val interaction = runCatching { services.agentInteractions?.attach(sessionId) }.getOrNull()
            val jobs = buildList {
                services.agentPresentation?.let { presentation ->
                    add(
                        scope.launch {
                            combine(
                                presentation.running(sessionId),
                                presentation.live(sessionId),
                                presentation.observeGoal(sessionId),
                            ) { running, live, goal ->
                                ServerEvent.LiveState(sessionId, running, live?.toDto(), goal)
                            }.distinctUntilChanged().collect { eventBus.publish(it) }
                        },
                    )
                }
                if (interaction != null) {
                    add(
                        scope.launch {
                            combine(interaction.approvals, interaction.questions) { approvals, questions ->
                                ServerEvent.InteractionsSnapshot(
                                    sessionId = sessionId,
                                    approvals = approvals.map { it.toDto() },
                                    questions = questions.map { it.toDto() },
                                )
                            }.distinctUntilChanged().collect { eventBus.publish(it) }
                        },
                    )
                }
                services.sessionPermissions?.let { permissions ->
                    add(
                        scope.launch {
                            permissions.observe(sessionId)
                                .distinctUntilChanged()
                                .collect { state -> eventBus.publish(ServerEvent.PermissionState(sessionId, state)) }
                        },
                    )
                }
                services.agentCommands?.let { cmds ->
                    add(
                        scope.launch {
                            cmds.pending(sessionId)
                                .distinctUntilChanged()
                                .collect { list ->
                                    eventBus.publish(
                                        ServerEvent.PendingQueueState(sessionId, list.map { it.toDto() }),
                                    )
                                }
                        },
                    )
                }
                services.todos?.let { todoSource ->
                    add(
                        scope.launch {
                            runCatching { todoSource.preload(sessionId) }
                            todoSource.list(sessionId)
                                .distinctUntilChanged()
                                .collect { items -> eventBus.publish(ServerEvent.TodoState(sessionId, items)) }
                        },
                    )
                }
            }
            entries[sessionId] = Entry(sessionId, interaction, jobs, AtomicInteger(if (incrementRef) 1 else 0))
        }
    }

    suspend fun unwatch(sessionId: String) {
        mutex.withLock {
            val entry = entries[sessionId] ?: return
            if (entry.refs.decrementAndGet() > 0) return
            entry.refs.set(0)
            entry.releaseJob?.cancel()
            entry.releaseJob = scope.launch {
                delay(RELEASE_GRACE_MS)
                val toClose = mutex.withLock {
                    val cur = entries[sessionId]
                    if (cur === entry && cur.refs.get() <= 0) {
                        entries.remove(sessionId)
                        cur
                    } else null
                }
                toClose?.closeEntry()
            }
        }
    }

    suspend fun snapshot(sessionId: String): SessionSnapshotDto {
        val presentation = services.agentPresentation
        val running = presentation?.let { runCatching { it.running(sessionId).first() }.getOrDefault(false) } ?: false
        val live = presentation?.let { runCatching { it.live(sessionId).first()?.toDto() }.getOrNull() }
        val goal = presentation?.observeGoal(sessionId)?.value
        val existingInteraction = entries[sessionId]?.interaction
        val approvals = existingInteraction?.let {
            runCatching { it.approvals.first().map { req -> req.toDto() } }.getOrDefault(emptyList())
        } ?: services.sessionPermissions?.let {
            runCatching { it.pending(sessionId).first().map { req -> req.toDto() } }.getOrDefault(emptyList())
        }.orEmpty()
        val questions = existingInteraction?.let {
            runCatching { it.questions.first().map { q -> q.toDto() } }.getOrDefault(emptyList())
        }.orEmpty()
        val permission = services.sessionPermissions?.let {
            runCatching { it.observe(sessionId).first() }.getOrDefault(SessionPermissionState())
        } ?: SessionPermissionState()
        val pending = services.agentCommands?.let {
            runCatching { it.pending(sessionId).first().map { item -> item.toDto() } }.getOrDefault(emptyList())
        }.orEmpty()
        val todos = services.todos?.let { src ->
            runCatching {
                src.preload(sessionId)
                src.list(sessionId).first()
            }.getOrDefault(emptyList())
        }.orEmpty()
        val activeParts = eventBus.activePartsSnapshot(sessionId)
        return SessionSnapshotDto(
            sessionId = sessionId,
            running = running,
            live = live,
            goal = goal,
            approvals = approvals,
            questions = questions,
            permission = permission,
            pending = pending,
            todos = todos,
            liveReplyId = activeParts?.replyId,
            liveReplyParts = activeParts?.parts,
            liveReplyRev = activeParts?.rev ?: 0L,
        )
    }

    suspend fun resolveApproval(
        sessionId: String,
        requestId: String,
        allow: Boolean,
        rememberPattern: String? = null,
    ): Boolean {
        val existing = entries[sessionId]?.interaction
        if (existing != null) {
            existing.resolveApproval(requestId, allow, rememberPattern)
            return true
        }
        val temporary = services.agentInteractions?.attach(sessionId) ?: return false
        return try {
            temporary.resolveApproval(requestId, allow, rememberPattern)
            true
        } finally {
            temporary.close()
        }
    }

    suspend fun answerQuestion(sessionId: String, questionId: String, answer: String): Boolean {
        val existing = entries[sessionId]?.interaction
        if (existing != null) {
            existing.answer(questionId, answer)
            return true
        }
        val temporary = services.agentInteractions?.attach(sessionId) ?: return false
        return try {
            temporary.answer(questionId, answer)
            true
        } finally {
            temporary.close()
        }
    }

    suspend fun clearAll() {
        val snapshot = mutex.withLock {
            orphanSweepJob?.cancel()
            orphanSweepJob = null
            val list = entries.values.toList()
            entries.clear()
            list
        }
        snapshot.forEach { it.closeEntry() }
    }

    fun close() {
        val list = entries.values.toList()
        entries.clear()
        orphanSweepJob?.cancel()
        orphanSweepJob = null
        list.forEach { it.closeEntry() }
    }

    private fun Entry.closeEntry() {
        releaseJob?.cancel()
        jobs.forEach { it.cancel() }
        runCatching { interaction?.close() }
    }

    companion object {
        private const val RELEASE_GRACE_MS = 5_000L
        private const val ORPHAN_SWEEP_DELAY_MS = 60_000L
    }
}
