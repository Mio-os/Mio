package com.mine.mio.core.remote

import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentOutputKind
import com.mine.mio.core.domain.session.AgentRetry
import com.mine.mio.core.domain.session.PendingMessage
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.QuestionOption
import com.mine.mio.core.domain.tool.ApprovalRememberOption
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.Goal
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionPermissionState
import com.mine.mio.core.model.TodoItem
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.LiveViewDto
import com.mine.mio.core.server.api.PendingMessageDto
import com.mine.mio.core.server.api.PendingQuestionDto
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.SessionSnapshotDto
import com.mine.mio.core.server.api.ToolApprovalDto
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 远端会话分类状态盒中心（对齐 OpenCode / Pi 统一事件流 + 薄投影模型）：
// 消费唯一 /events 流，将各会话的 running/live/goal/approvals/questions/permission/pending/todos
// 分盒存进独立 StateFlow，彻底消灭 replay 缓冲区挤丢审批弹窗；并在首次 watch 及断线重连时通过
// POST /sessions/{id}/watch 一次性原子拉齐全部实时快照（含 liveReplyParts/liveReplyRev 水合）。
internal class RemoteSessionHub(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
    private val retryBaseDelayMs: Long = DEFAULT_WATCH_RETRY_BASE_DELAY_MS,
    private val maxWatchRetryAttempts: Int = DEFAULT_MAX_WATCH_RETRY_ATTEMPTS,
) {
    private enum class WatchSyncOutcome { CONVERGED, SYNCED, TRANSIENT_FAILURE }
    internal data class DomainVersions(
        val interactions: Long,
        val pendingQueue: Long,
        val todos: Long,
        val permission: Long,
        val liveState: Long,
    )

    internal class SessionBox {
        val running = MutableStateFlow(false)
        val live = MutableStateFlow<AgentLiveView?>(null)
        val goal = MutableStateFlow<Goal?>(null)
        val approvals = MutableStateFlow<List<ToolApprovalRequest>>(emptyList())
        val questions = MutableStateFlow<List<PendingQuestion>>(emptyList())
        val permission = MutableStateFlow(SessionPermissionState())
        val pending = MutableStateFlow<List<PendingMessage>>(emptyList())
        val todos = MutableStateFlow<List<TodoItem>>(emptyList())
        val refs = AtomicInteger(0)
        val hydrated = AtomicBoolean(false)
        val watchMutex = Mutex()
        @Volatile
        var serverWatched = false
        val watchSyncGeneration = AtomicLong(0L)
        var syncedGeneration = 0L
        val reconcileRunning = AtomicBoolean(false)
        val reconcileRequested = AtomicBoolean(false)
        val interactionsVersion = AtomicLong(0L)
        val pendingQueueVersion = AtomicLong(0L)
        val todosVersion = AtomicLong(0L)
        val permissionVersion = AtomicLong(0L)
        val liveStateVersion = AtomicLong(0L)

        fun captureVersions(): DomainVersions = synchronized(this) {
            DomainVersions(
                interactions = interactionsVersion.get(),
                pendingQueue = pendingQueueVersion.get(),
                todos = todosVersion.get(),
                permission = permissionVersion.get(),
                liveState = liveStateVersion.get(),
            )
        }
    }

    internal val partsReconstructor = RemotePartsReconstructor()
    // 单点解码后热扇出到全部展示事件订阅者（ChatGenerationHost、AgentLiveUpdateCoordinator、子代理等）：
    // 绝不在冷 Flow 的 mapNotNull 里按订阅者重复调 partsReconstructor.applyDelta，彻底根除多订阅者互相吞帧（Duplicate）。
    private val displaySubscribers = CopyOnWriteArrayList<Channel<AgentDisplayEvent>>()
    private val displayClosed = AtomicBoolean(false)
    internal val displayEvents: Flow<AgentDisplayEvent> = flow {
        if (displayClosed.get()) return@flow
        val ch = Channel<AgentDisplayEvent>(Channel.UNLIMITED)
        displaySubscribers.add(ch)
        if (displayClosed.get()) {
            displaySubscribers.remove(ch)
            ch.close()
            return@flow
        }
        try {
            for (event in ch) emit(event)
        } finally {
            displaySubscribers.remove(ch)
            ch.close()
        }
    }

    private fun closeDisplaySubscribers() {
        displayClosed.set(true)
        val active = displaySubscribers.toList()
        displaySubscribers.clear()
        active.forEach { it.close() }
    }

    private fun broadcastDisplay(event: AgentDisplayEvent) {
        for (sub in displaySubscribers) {
            sub.trySend(event)
        }
    }

    private val boxes = ConcurrentHashMap<String, SessionBox>()
    private val inFlightSnapshots = ConcurrentHashMap.newKeySet<String>()

    init {
        stream.scope.launch {
            try {
                stream.events.collect { env ->
                when (val ev = env.event) {
                    is ServerEvent.DisplayStarted -> {
                        val b = box(ev.sessionId)
                        synchronized(b) {
                            b.liveStateVersion.incrementAndGet()
                            b.running.value = true
                        }
                        broadcastDisplay(AgentDisplayEvent.Started(ev.sessionId, ev.replyId))
                    }
                    is ServerEvent.DisplayParts -> {
                        val b = box(ev.sessionId)
                        val parts = synchronized(b) {
                            b.liveStateVersion.incrementAndGet()
                            b.running.value = true
                            partsReconstructor.applyFull(ev.sessionId, ev.replyId, ev.parts)
                        }
                        broadcastDisplay(AgentDisplayEvent.Parts(ev.sessionId, ev.replyId, parts))
                    }
                    is ServerEvent.DisplayPartsDelta -> {
                        val b = box(ev.sessionId)
                        val r = synchronized(b) {
                            b.running.value = true
                            partsReconstructor.applyDelta(ev).also { res ->
                                if (res is RemotePartsReconstructor.DeltaResult.Applied) {
                                    b.liveStateVersion.incrementAndGet()
                                }
                            }
                        }
                        when (r) {
                            is RemotePartsReconstructor.DeltaResult.Applied ->
                                broadcastDisplay(AgentDisplayEvent.PartDeltas(ev.sessionId, ev.replyId, r.deltas))
                            RemotePartsReconstructor.DeltaResult.Duplicate -> Unit
                            RemotePartsReconstructor.DeltaResult.NeedSnapshot -> {
                                if (inFlightSnapshots.add(ev.sessionId)) {
                                    stream.scope.launch {
                                        try {
                                            refreshSnapshot(ev.sessionId)
                                        } finally {
                                            inFlightSnapshots.remove(ev.sessionId)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    is ServerEvent.DisplayStats -> {
                        broadcastDisplay(AgentDisplayEvent.Stats(ev.sessionId, ev.replyId, ev.usage, ev.stats))
                    }
                    is ServerEvent.DisplayEnded -> {
                        val b = box(ev.sessionId)
                        synchronized(b) {
                            b.liveStateVersion.incrementAndGet()
                            b.interactionsVersion.incrementAndGet()
                            b.running.value = false
                            b.live.value = null
                            b.approvals.value = emptyList()
                            b.questions.value = emptyList()
                            partsReconstructor.clear(ev.sessionId, ev.replyId)
                        }
                        broadcastDisplay(AgentDisplayEvent.Ended(ev.sessionId, ev.replyId))
                    }
                    is ServerEvent.DisplayFailed -> {
                        val b = box(ev.sessionId)
                        synchronized(b) {
                            b.liveStateVersion.incrementAndGet()
                            b.interactionsVersion.incrementAndGet()
                            b.running.value = false
                            b.live.value = null
                            b.approvals.value = emptyList()
                            b.questions.value = emptyList()
                            partsReconstructor.clearSession(ev.sessionId)
                        }
                        broadcastDisplay(AgentDisplayEvent.Failed(ev.sessionId, ev.message, ev.runId))
                    }
                    is ServerEvent.HookExecuted -> {
                        broadcastDisplay(
                            AgentDisplayEvent.HookExecuted(
                                sessionId = ev.sessionId,
                                hookId = ev.hookId,
                                event = ev.event,
                                outcome = ev.outcome,
                                durationMs = ev.durationMs,
                                detail = ev.detail,
                                runId = ev.runId,
                            ),
                        )
                    }
                    is ServerEvent.Terminal -> {
                        val b = box(ev.sessionId)
                        synchronized(b) {
                            b.liveStateVersion.incrementAndGet()
                            b.interactionsVersion.incrementAndGet()
                            b.running.value = false
                            b.live.value = null
                            b.approvals.value = emptyList()
                            b.questions.value = emptyList()
                            partsReconstructor.clearSession(ev.sessionId)
                        }
                    }
                    is ServerEvent.LiveState -> {
                        val b = box(ev.sessionId)
                        synchronized(b) {
                            b.liveStateVersion.incrementAndGet()
                            b.running.value = ev.running
                            b.live.value = ev.live?.toDomain()
                            b.goal.value = ev.goal
                        }
                    }
                    is ServerEvent.InteractionsSnapshot -> {
                        val b = box(ev.sessionId)
                        synchronized(b) {
                            b.interactionsVersion.incrementAndGet()
                            b.approvals.value = ev.approvals.map { it.toDomain() }
                            b.questions.value = ev.questions.map { it.toDomain() }
                        }
                    }
                    is ServerEvent.PermissionState -> {
                        val b = box(ev.sessionId)
                        synchronized(b) {
                            b.permissionVersion.incrementAndGet()
                            b.permission.value = ev.state
                        }
                    }
                    is ServerEvent.PendingQueueState -> {
                        val b = box(ev.sessionId)
                        synchronized(b) {
                            b.pendingQueueVersion.incrementAndGet()
                            b.pending.value = ev.items.map { it.toDomain() }
                        }
                    }
                    is ServerEvent.TodoState -> {
                        val b = box(ev.sessionId)
                        synchronized(b) {
                            b.todosVersion.incrementAndGet()
                            b.todos.value = ev.items
                        }
                    }
                    is ServerEvent.SessionSnapshot -> applySnapshot(ev.snapshot)
                    is ServerEvent.Invalidate -> {
                        if (ev.scope == InvalidateScopes.ALL) {
                            boxes.values.forEach {
                                it.hydrated.set(false)
                                it.watchSyncGeneration.incrementAndGet()
                            }
                            reconcileWatchedSessions()
                        } else if (ev.scope == InvalidateScopes.SESSIONS && !ev.id.isNullOrBlank()) {
                            val b = boxes[ev.id]
                            if (b != null && b.refs.get() <= 0 && !b.running.value && !b.reconcileRunning.get() && !b.serverWatched) {
                                boxes.remove(ev.id, b)
                            }
                        }
                    }
                    is ServerEvent.Heartbeat -> Unit
                }
            }
            } finally {
                closeDisplaySubscribers()
            }
        }
    }

    private fun box(sessionId: String): SessionBox = boxes.computeIfAbsent(sessionId) { SessionBox() }

    fun watchedSessionIds(): Set<String> =
        boxes.entries.filter { it.value.refs.get() > 0 }.mapTo(mutableSetOf()) { it.key }

    fun isRunning(sessionId: String): Boolean = boxes[sessionId]?.running?.value == true

    fun currentPending(sessionId: String): List<PendingMessage> = boxes[sessionId]?.pending?.value.orEmpty()

    fun goalStateFlow(sessionId: String): StateFlow<Goal?> = box(sessionId).goal.asStateFlow()

    fun applyPermission(sessionId: String, state: SessionPermissionState) {
        val b = box(sessionId)
        synchronized(b) {
            b.permissionVersion.incrementAndGet()
            b.permission.value = state
        }
    }

    fun optimisticRemovePending(sessionId: String, pendingId: String) {
        val b = boxes[sessionId] ?: return
        synchronized(b) {
            b.pendingQueueVersion.incrementAndGet()
            b.pending.value = b.pending.value.filterNot { it.id == pendingId }
        }
    }

    fun applySnapshot(snapshot: SessionSnapshotDto, captured: DomainVersions? = null) {
        val b = box(snapshot.sessionId)
        var hydratedParts: Pair<String, List<com.mine.mio.core.model.ChatMessagePart>>? = null
        synchronized(b) {
            b.hydrated.set(true)
            if (captured == null || b.liveStateVersion.get() == captured.liveState) {
                b.liveStateVersion.incrementAndGet()
                b.running.value = snapshot.running
                b.live.value = snapshot.live?.toDomain()
                b.goal.value = snapshot.goal
                val liveReplyId = snapshot.liveReplyId
                val liveReplyParts = snapshot.liveReplyParts
                if (snapshot.running && !liveReplyId.isNullOrBlank() && liveReplyParts != null) {
                    val hydrated = partsReconstructor.hydrate(
                        snapshot.sessionId,
                        liveReplyId,
                        liveReplyParts,
                        snapshot.liveReplyRev,
                    )
                    if (hydrated != null) {
                        hydratedParts = liveReplyId to hydrated
                    }
                } else if (!snapshot.running) {
                    partsReconstructor.clearSession(snapshot.sessionId)
                }
            }
            if (captured == null || b.interactionsVersion.get() == captured.interactions) {
                b.interactionsVersion.incrementAndGet()
                b.approvals.value = snapshot.approvals.map { it.toDomain() }
                b.questions.value = snapshot.questions.map { it.toDomain() }
            }
            if (captured == null || b.permissionVersion.get() == captured.permission) {
                b.permissionVersion.incrementAndGet()
                b.permission.value = snapshot.permission
            }
            if (captured == null || b.pendingQueueVersion.get() == captured.pendingQueue) {
                b.pendingQueueVersion.incrementAndGet()
                b.pending.value = snapshot.pending.map { it.toDomain() }
            }
            if (captured == null || b.todosVersion.get() == captured.todos) {
                b.todosVersion.incrementAndGet()
                b.todos.value = snapshot.todos
            }
        }
        hydratedParts?.let { (replyId, parts) ->
            broadcastDisplay(AgentDisplayEvent.Parts(snapshot.sessionId, replyId, parts))
        }
    }

    suspend fun ensureHydrated(sessionId: String): Boolean {
        if (sessionId.isBlank()) return false
        val existing = boxes[sessionId]
        if (existing != null && existing.hydrated.get() && existing.refs.get() > 0) return true
        return refreshSnapshot(sessionId)
    }

    suspend fun refreshSnapshot(sessionId: String): Boolean {
        if (sessionId.isBlank()) return false
        val b = box(sessionId)
        return try {
            if (b.refs.get() > 0) {
                b.watchMutex.withLock {
                    val captured = b.captureVersions()
                    val targetGen = b.watchSyncGeneration.get()
                    val snap = if (b.refs.get() > 0) {
                        val res = client.postEmpty<SessionSnapshotDto>("/sessions/${enc(sessionId)}/watch")
                        b.serverWatched = true
                        b.syncedGeneration = targetGen
                        res
                    } else {
                        client.get<SessionSnapshotDto>("/sessions/${enc(sessionId)}/snapshot")
                    }
                    applySnapshot(snap, captured)
                }
            } else {
                val captured = b.captureVersions()
                val snap = client.get<SessionSnapshotDto>("/sessions/${enc(sessionId)}/snapshot")
                applySnapshot(snap, captured)
            }
            true
        } catch (c: CancellationException) {
            throw c
        } catch (err: Throwable) {
            MineLog.w(TAG, "刷新会话快照失败 (sessionId=$sessionId): ${err.javaClass.simpleName}: ${err.message}")
            false
        }
    }

    fun acquireWatch(sessionId: String): AutoCloseable {
        if (sessionId.isBlank()) return AutoCloseable {}
        val b = box(sessionId)
        val count = b.refs.incrementAndGet()
        if (count == 1) {
            scheduleWatchReconcile(sessionId, b)
        }
        val released = AtomicBoolean(false)
        return AutoCloseable {
            if (!released.compareAndSet(false, true)) return@AutoCloseable
            val left = b.refs.updateAndGet { cur -> (cur - 1).coerceAtLeast(0) }
            if (left == 0) {
                scheduleWatchReconcile(sessionId, b)
            }
        }
    }

    private fun scheduleWatchReconcile(sessionId: String, b: SessionBox) {
        b.reconcileRequested.set(true)
        if (!b.reconcileRunning.compareAndSet(false, true)) return
        stream.scope.launch {
            try {
                reconcileSessionWatch(sessionId, b)
            } finally {
                b.reconcileRunning.set(false)
                if (b.reconcileRequested.get() && stream.scope.isActive) {
                    scheduleWatchReconcile(sessionId, b)
                }
            }
        }
    }

    private suspend fun reconcileSessionWatch(sessionId: String, b: SessionBox) {
        var transientAttempt = 0
        while (stream.scope.isActive) {
            b.reconcileRequested.set(false)
            val outcome = b.watchMutex.withLock {
                stepSessionWatchLocked(sessionId, b, transientAttempt + 1)
            }
            when (outcome) {
                WatchSyncOutcome.CONVERGED -> {
                    transientAttempt = 0
                    if (!b.reconcileRequested.get()) return
                }
                WatchSyncOutcome.SYNCED -> {
                    transientAttempt = 0
                }
                WatchSyncOutcome.TRANSIENT_FAILURE -> {
                    transientAttempt++
                    if (transientAttempt > maxWatchRetryAttempts) {
                        MineLog.w(TAG, "会话 watch/unwatch 达到最大重试上限 ($maxWatchRetryAttempts)，停止退避 (sessionId=$sessionId)")
                        return
                    }
                    delay(watchRetryDelayMs(transientAttempt))
                }
            }
        }
    }

    private suspend fun stepSessionWatchLocked(sessionId: String, b: SessionBox, attempt: Int): WatchSyncOutcome {
        val desiredWatched = b.refs.get() > 0
        val targetGen = b.watchSyncGeneration.get()
        val needsWatch = desiredWatched && (!b.serverWatched || b.syncedGeneration != targetGen || !b.hydrated.get())
        val needsUnwatch = !desiredWatched && b.serverWatched
        if (needsWatch) return syncWatchLocked(sessionId, b, targetGen, attempt)
        if (needsUnwatch) return syncUnwatchLocked(sessionId, b, attempt)
        return WatchSyncOutcome.CONVERGED
    }

    private suspend fun syncWatchLocked(
        sessionId: String,
        b: SessionBox,
        targetGen: Long,
        attempt: Int,
    ): WatchSyncOutcome {
        val captured = b.captureVersions()
        return try {
            val snap = client.postEmpty<SessionSnapshotDto>("/sessions/${enc(sessionId)}/watch")
            b.serverWatched = true
            b.syncedGeneration = targetGen
            applySnapshot(snap, captured)
            WatchSyncOutcome.SYNCED
        } catch (c: CancellationException) {
            throw c
        } catch (err: Throwable) {
            MineLog.w(TAG, "会话 watch 同步失败 (sessionId=$sessionId, attempt=$attempt): ${err.javaClass.simpleName}: ${err.message}")
            WatchSyncOutcome.TRANSIENT_FAILURE
        }
    }

    private suspend fun syncUnwatchLocked(sessionId: String, b: SessionBox, attempt: Int): WatchSyncOutcome {
        return try {
            client.postEmpty<BoolResponseDto>("/sessions/${enc(sessionId)}/unwatch")
            b.serverWatched = false
            WatchSyncOutcome.SYNCED
        } catch (c: CancellationException) {
            throw c
        } catch (err: Throwable) {
            MineLog.w(TAG, "会话 unwatch 同步失败 (sessionId=$sessionId, attempt=$attempt): ${err.javaClass.simpleName}: ${err.message}")
            WatchSyncOutcome.TRANSIENT_FAILURE
        }
    }

    private fun watchRetryDelayMs(attempt: Int): Long {
        val shift = (attempt - 1).coerceIn(0, 6)
        return (retryBaseDelayMs * (1L shl shift)).coerceAtMost(MAX_WATCH_RETRY_DELAY_MS)
    }

    private fun <T> observeBox(sessionId: String, pick: (SessionBox) -> StateFlow<T>): Flow<T> = channelFlow {
        val lease = acquireWatch(sessionId)
        try {
            pick(box(sessionId)).collect { send(it) }
        } finally {
            lease.close()
        }
    }.distinctUntilChanged()

    fun observeRunning(sessionId: String): Flow<Boolean> = observeBox(sessionId) { it.running }
    fun observeLive(sessionId: String): Flow<AgentLiveView?> = observeBox(sessionId) { it.live }
    fun observeApprovals(sessionId: String): Flow<List<ToolApprovalRequest>> = observeBox(sessionId) { it.approvals }
    fun observeQuestions(sessionId: String): Flow<List<PendingQuestion>> = observeBox(sessionId) { it.questions }
    fun observePermission(sessionId: String): Flow<SessionPermissionState> = observeBox(sessionId) { it.permission }
    fun observePending(sessionId: String): Flow<List<PendingMessage>> = observeBox(sessionId) { it.pending }
    fun observeTodos(sessionId: String): Flow<List<TodoItem>> = observeBox(sessionId) { it.todos }

    private fun reconcileWatchedSessions() {
        val active = watchedSessionIds()
        active.forEach { sid ->
            scheduleWatchReconcile(sid, box(sid))
        }
    }

    companion object {
        private const val TAG = "RemoteSessionHub"
        private const val DEFAULT_WATCH_RETRY_BASE_DELAY_MS = 200L
        private const val MAX_WATCH_RETRY_DELAY_MS = 2_000L
        private const val DEFAULT_MAX_WATCH_RETRY_ATTEMPTS = 4
    }
}

internal fun LiveViewDto.toDomain(): AgentLiveView = AgentLiveView(
    replyId = replyId,
    phase = AgentLiveView.Phase.entries.firstOrNull { it.name == phase } ?: AgentLiveView.Phase.ASSEMBLING,
    flowNode = flowNode,
    retry = retry?.let { AgentRetry(it.attempt, it.maxAttempts, it.reason, it.delayMs) },
    runId = runId,
    output = output?.let { name -> AgentOutputKind.entries.firstOrNull { it.name == name } },
    awaitingConfirmation = awaitingConfirmation,
    activity = activity?.let { com.mine.mio.core.domain.session.AgentActivity(it.hookId, it.stage, it.label) },
)

internal fun ToolApprovalDto.toDomain(): ToolApprovalRequest =
    ToolApprovalRequest(
        id = id,
        sessionId = sessionId,
        toolName = toolName,
        displayText = displayText,
        rememberOption = rememberOption?.let { ApprovalRememberOption(it.pattern, it.label) },
        riskWarning = riskWarning,
    )

internal fun PendingQuestionDto.toDomain(): PendingQuestion = PendingQuestion(
    id = id,
    question = question,
    options = options.map { QuestionOption(it.label, it.description) },
    multiSelect = multiSelect,
    createdAt = createdAt,
    header = header,
    sessionId = sessionId,
    rootSessionId = rootSessionId,
)

internal fun PendingMessageDto.toDomain(): PendingMessage = PendingMessage(
    id = id,
    preview = preview,
    kind = PendingMessage.Kind.entries.firstOrNull { it.name == kind } ?: PendingMessage.Kind.TURN,
    source = RunSource.entries.firstOrNull { it.name == source } ?: RunSource.USER,
    parts = parts,
    message = PromptMessage(role = "user", texts = texts),
)
