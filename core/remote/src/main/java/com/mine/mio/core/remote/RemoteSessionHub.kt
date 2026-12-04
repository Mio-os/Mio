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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

// 远端会话分类状态盒中心（对齐 OpenCode / Pi 统一事件流 + 薄投影模型）：
// 消费唯一 /events 流，将各会话的 running/live/goal/approvals/questions/permission/pending/todos
// 分盒存进独立 StateFlow，彻底消灭 replay 缓冲区挤丢审批弹窗；并在首次 watch 及断线重连时通过
// POST /sessions/{id}/watch 一次性原子拉齐全部实时快照（含 liveReplyParts/liveReplyRev 水合）。
internal class RemoteSessionHub(
    private val client: RemoteHttpClient,
    private val stream: ServerEventStream,
) {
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
    }

    internal val partsReconstructor = RemotePartsReconstructor()
    // 单点解码后热扇出到全部展示事件订阅者（ChatGenerationHost、AgentLiveUpdateCoordinator、子代理等）：
    // 绝不在冷 Flow 的 mapNotNull 里按订阅者重复调 partsReconstructor.applyDelta，彻底根除多订阅者互相吞帧（Duplicate）。
    private val displaySubscribers = CopyOnWriteArrayList<Channel<AgentDisplayEvent>>()
    internal val displayEvents: Flow<AgentDisplayEvent> = flow {
        val ch = Channel<AgentDisplayEvent>(Channel.UNLIMITED)
        displaySubscribers.add(ch)
        try {
            for (event in ch) emit(event)
        } finally {
            displaySubscribers.remove(ch)
            ch.close()
        }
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
            stream.events.collect { env ->
                when (val ev = env.event) {
                    is ServerEvent.DisplayStarted -> {
                        box(ev.sessionId).running.value = true
                        broadcastDisplay(AgentDisplayEvent.Started(ev.sessionId, ev.replyId))
                    }
                    is ServerEvent.DisplayParts -> {
                        box(ev.sessionId).running.value = true
                        val parts = partsReconstructor.applyFull(ev.sessionId, ev.replyId, ev.parts)
                        broadcastDisplay(AgentDisplayEvent.Parts(ev.sessionId, ev.replyId, parts))
                    }
                    is ServerEvent.DisplayPartsDelta -> {
                        box(ev.sessionId).running.value = true
                        when (val r = partsReconstructor.applyDelta(ev)) {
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
                        box(ev.sessionId).running.value = false
                        partsReconstructor.clear(ev.sessionId, ev.replyId)
                        broadcastDisplay(AgentDisplayEvent.Ended(ev.sessionId, ev.replyId))
                    }
                    is ServerEvent.DisplayFailed -> {
                        box(ev.sessionId).running.value = false
                        partsReconstructor.clearSession(ev.sessionId)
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
                        box(ev.sessionId).running.value = false
                    }
                    is ServerEvent.LiveState -> {
                        val b = box(ev.sessionId)
                        b.running.value = ev.running
                        b.live.value = ev.live?.toDomain()
                        b.goal.value = ev.goal
                    }
                    is ServerEvent.InteractionsSnapshot -> {
                        val b = box(ev.sessionId)
                        b.approvals.value = ev.approvals.map { it.toDomain() }
                        b.questions.value = ev.questions.map { it.toDomain() }
                    }
                    is ServerEvent.PermissionState -> {
                        box(ev.sessionId).permission.value = ev.state
                    }
                    is ServerEvent.PendingQueueState -> {
                        box(ev.sessionId).pending.value = ev.items.map { it.toDomain() }
                    }
                    is ServerEvent.TodoState -> {
                        box(ev.sessionId).todos.value = ev.items
                    }
                    is ServerEvent.SessionSnapshot -> applySnapshot(ev.snapshot)
                    is ServerEvent.Invalidate -> {
                        if (ev.scope == InvalidateScopes.ALL) {
                            boxes.values.forEach { it.hydrated.set(false) }
                            reconcileWatchedSessions()
                        } else if (ev.scope == InvalidateScopes.SESSIONS && !ev.id.isNullOrBlank()) {
                            val b = boxes[ev.id]
                            if (b != null && b.refs.get() <= 0 && !b.running.value) {
                                boxes.remove(ev.id, b)
                            }
                        }
                    }
                    is ServerEvent.Heartbeat -> Unit
                }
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
        box(sessionId).permission.value = state
    }

    fun optimisticRemovePending(sessionId: String, pendingId: String) {
        val b = boxes[sessionId] ?: return
        b.pending.value = b.pending.value.filterNot { it.id == pendingId }
    }

    fun applySnapshot(snapshot: SessionSnapshotDto) {
        val b = box(snapshot.sessionId)
        b.hydrated.set(true)
        b.running.value = snapshot.running
        b.live.value = snapshot.live?.toDomain()
        b.goal.value = snapshot.goal
        b.approvals.value = snapshot.approvals.map { it.toDomain() }
        b.questions.value = snapshot.questions.map { it.toDomain() }
        b.permission.value = snapshot.permission
        b.pending.value = snapshot.pending.map { it.toDomain() }
        b.todos.value = snapshot.todos
        val liveReplyId = snapshot.liveReplyId
        val liveReplyParts = snapshot.liveReplyParts
        if (snapshot.running && !liveReplyId.isNullOrBlank() && liveReplyParts != null) {
            val hydrated = partsReconstructor.hydrate(snapshot.sessionId, liveReplyId, liveReplyParts, snapshot.liveReplyRev)
            if (hydrated != null) {
                broadcastDisplay(AgentDisplayEvent.Parts(snapshot.sessionId, liveReplyId, hydrated))
            }
        } else if (!snapshot.running) {
            partsReconstructor.clearSession(snapshot.sessionId)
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
        return runCatching {
            val snap = if ((boxes[sessionId]?.refs?.get() ?: 0) > 0) {
                client.postEmpty<SessionSnapshotDto>("/sessions/${enc(sessionId)}/watch")
            } else {
                client.get<SessionSnapshotDto>("/sessions/${enc(sessionId)}/snapshot")
            }
            applySnapshot(snap)
            true
        }.getOrDefault(false)
    }

    fun acquireWatch(sessionId: String): AutoCloseable {
        if (sessionId.isBlank()) return AutoCloseable {}
        val b = box(sessionId)
        val count = b.refs.incrementAndGet()
        if (count == 1) {
            stream.scope.launch {
                runCatching {
                    val snap = client.postEmpty<SessionSnapshotDto>("/sessions/${enc(sessionId)}/watch")
                    applySnapshot(snap)
                }
            }
        }
        val released = AtomicBoolean(false)
        return AutoCloseable {
            if (!released.compareAndSet(false, true)) return@AutoCloseable
            val left = b.refs.updateAndGet { cur -> (cur - 1).coerceAtLeast(0) }
            if (left == 0) {
                stream.scope.launch {
                    runCatching { client.postEmpty<BoolResponseDto>("/sessions/${enc(sessionId)}/unwatch") }
                }
            }
        }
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
            stream.scope.launch {
                runCatching {
                    val snap = client.postEmpty<SessionSnapshotDto>("/sessions/${enc(sid)}/watch")
                    applySnapshot(snap)
                }
            }
        }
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
