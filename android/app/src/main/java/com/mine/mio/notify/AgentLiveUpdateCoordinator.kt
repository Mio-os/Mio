package com.mine.mio.notify

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentTerminalEvent
import com.mine.mio.core.domain.session.AgentTerminalKind
import com.mine.mio.core.domain.session.InteractionClient
import com.mine.mio.core.domain.tool.PendingQuestion
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.log.MineLog
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 进程级流体云协调器：监听全内核运行态（聊天 + 桌宠统一覆盖），在后台挂载审批宿主引用、节流刷新流体云并处理按钮决议。
class AgentLiveUpdateCoordinator internal constructor(
    private val presentation: AgentPresentation,
    private val interactions: AgentInteractions,
    private val commands: AgentCommands,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val settings: SettingsRepository,
    private val isForeground: StateFlow<Boolean>,
    private val sink: AgentLiveUpdateSink,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private class SessionTrack(
        val sessionId: String,
        val startedAtMs: Long,
        var liveView: AgentLiveView? = null,
        val partBuffer: com.mine.mio.core.model.LivePartBuffer = com.mine.mio.core.model.LivePartBuffer(),
        var approvals: List<ToolApprovalRequest> = emptyList(),
        var questions: List<PendingQuestion> = emptyList(),
        var meta: LiveSessionMeta = LiveSessionMeta(),
        var seenInBackground: Boolean = false,
        var liveJob: Job? = null,
        var metaJob: Job? = null,
        var interactionClient: InteractionClient? = null,
        var attachJob: Job? = null,
        var approvalJob: Job? = null,
        var questionJob: Job? = null,
    ) {
        fun toSnapshot(): LiveSessionSnapshot = LiveSessionSnapshot(
            sessionId = sessionId,
            startedAtMs = startedAtMs,
            liveView = liveView,
            parts = partBuffer.snapshot(),
            approvals = approvals,
            questions = questions,
            meta = meta,
        )
    }

    private val started = AtomicBoolean(false)
    private val mutex = Mutex()
    private val tracks = linkedMapOf<String, SessionTrack>()

    private var enabled: Boolean = true
    private var dismissedByUser: Boolean = false
    private var throttleJob: Job? = null
    private var lastRenderedAtMs: Long = 0L
    private var lastRenderedModel: LiveNotificationModel? = null
    private var lastAlertKey: String? = null
    private var liveShowing: Boolean = false

    fun ensureStarted() {
        if (!started.compareAndSet(false, true)) return
        enabled = runCatching { settings.preferenceSettingsSnapshot().liveUpdateNotification }.getOrDefault(true)
        scope.launch {
            settings.preferenceSettings
                .map { it.liveUpdateNotification }
                .distinctUntilChanged()
                .collect { value -> onEnabledChanged(value) }
        }
        scope.launch {
            isForeground.collect { fg -> onForegroundChanged(fg) }
        }
        scope.launch {
            presentation.events.collect { event -> onDisplayEvent(event) }
        }
        scope.launch {
            presentation.terminalEvents.collect { event -> onTerminalEvent(event) }
        }
    }

    fun onAvatarLoaded() {
        scope.launch {
            mutex.withLock {
                if (liveShowing && canDisplayLiveLocked()) {
                    lastRenderedModel = null
                    scheduleRenderLocked(true)
                }
            }
        }
    }

    fun handleApprovalAction(sessionId: String, requestId: String, allow: Boolean, rememberPattern: String?) {
        scope.launch { handleApprovalActionSuspend(sessionId, requestId, allow, rememberPattern) }
    }

    suspend fun handleApprovalActionSuspend(
        sessionId: String,
        requestId: String,
        allow: Boolean,
        rememberPattern: String?,
    ) {
        val client = mutex.withLock {
            tracks[sessionId]?.interactionClient
        } ?: return
        // 绝不持锁发起远程审批 HTTP 调用，避免弱网/超时阻塞整个流体云协调器状态机。
        val resolved = runSuspendCatching {
            client.resolveApproval(requestId, allow, rememberPattern)
            true
        }.onFailure { MineLog.w(TAG, "流体云审批回传失败 sessionId=$sessionId", it) }.getOrDefault(false)
        if (resolved) {
            mutex.withLock {
                // 乐观清理已处理项，立刻切回进行中流体云（若审批队列另有下一项，Flow 会紧接着刷新）
                tracks[sessionId]?.let { t ->
                    t.approvals = t.approvals.filterNot { it.id == requestId }
                }
                scheduleRenderLocked(forceImmediate = true)
            }
        }
    }

    fun handleStopAction(sessionId: String) {
        commands.stopSession(sessionId)
    }

    suspend fun handleStopActionSuspend(sessionId: String) {
        runSuspendCatching { commands.cancelSession(sessionId) }
            .onFailure { commands.stopSession(sessionId) }
    }

    // 用户手动划掉通知：若仍在后台且挂着审批，立刻释放审批宿主引用避免永久挂起。
    fun handleDismissed() {
        scope.launch {
            mutex.withLock {
                dismissedByUser = true
                liveShowing = false
                throttleJob?.cancel()
                throttleJob = null
                tracks.values.forEach(::detachInteractionLocked)
            }
        }
    }

    private suspend fun onEnabledChanged(newEnabled: Boolean) {
        mutex.withLock {
            enabled = newEnabled
            if (!newEnabled) {
                clearVisualAndHostsLocked()
            } else if (tracks.isNotEmpty() && sink.canNotify()) {
                dismissedByUser = false
                attachAllHostsLocked()
                if (!isForeground.value) {
                    scheduleRenderLocked(forceImmediate = true)
                }
            }
        }
    }

    private suspend fun onForegroundChanged(foreground: Boolean) {
        mutex.withLock {
            if (foreground) {
                cancelLiveVisualLocked()
                dismissedByUser = false
            } else {
                dismissedByUser = false
                if (enabled && tracks.isNotEmpty() && sink.canNotify()) {
                    tracks.values.forEach { it.seenInBackground = true }
                    attachAllHostsLocked()
                    scheduleRenderLocked(forceImmediate = true)
                }
            }
        }
    }

    private suspend fun onDisplayEvent(event: AgentDisplayEvent) {
        when (event) {
            is AgentDisplayEvent.Started -> mutex.withLock {
                val track = ensureTrackLocked(event.sessionId)
                track.partBuffer.clear()
                dismissedByUser = false
                if (enabled && sink.canNotify()) {
                    // 活跃即持引用（与前台 ChatPermissions 共用计数），消除 onPause→onStop 切换间隙误拒审批。
                    requestAttachInteractionLocked(track)
                    if (!isForeground.value) {
                        track.seenInBackground = true
                        scheduleRenderLocked(forceImmediate = true)
                    }
                }
            }
            is AgentDisplayEvent.Parts -> mutex.withLock {
                val track = ensureTrackLocked(event.sessionId)
                track.partBuffer.reset(event.parts)
                handleStreamingTrackUpdateLocked(track)
            }
            is AgentDisplayEvent.PartDeltas -> mutex.withLock {
                val track = ensureTrackLocked(event.sessionId)
                track.partBuffer.apply(event.deltas)
                handleStreamingTrackUpdateLocked(track)
            }
            is AgentDisplayEvent.Ended,
            is AgentDisplayEvent.Failed,
            is AgentDisplayEvent.Stats,
            is AgentDisplayEvent.HookExecuted,
            -> Unit
        }
    }

    private suspend fun onTerminalEvent(event: AgentTerminalEvent) {
        val completedPayload = mutex.withLock {
            val track = tracks.remove(event.sessionId)
            if (track != null) {
                track.liveJob?.cancel()
                track.metaJob?.cancel()
                detachInteractionLocked(track)
            }
            val shouldPostDone = event.kind == AgentTerminalKind.COMPLETED &&
                enabled &&
                !isForeground.value &&
                track != null &&
                track.seenInBackground &&
                sink.canNotify()
            val payload = if (shouldPostDone) {
                Triple(track.sessionId, track.meta, LiveUpdateDerivation.extractFinalPreview(track.partBuffer.snapshot()))
            } else {
                null
            }
            if (tracks.isEmpty()) {
                cancelLiveVisualLocked()
            } else if (!isForeground.value && enabled && !dismissedByUser && sink.canNotify()) {
                scheduleRenderLocked(forceImmediate = true)
            }
            payload
        }
        completedPayload?.let { (sessionId, meta, preview) ->
            sink.postCompleted(sessionId, meta, preview)
        }
    }

    private fun handleStreamingTrackUpdateLocked(track: SessionTrack) {
        if (!enabled || dismissedByUser) return
        val foreground = isForeground.value
        val needsAttach = track.interactionClient == null && track.attachJob?.isActive != true
        // 前台且审批宿主已挂载时直接短路，避免每帧吐字触发 NotificationManager.areNotificationsEnabled() 同步 Binder IPC。
        if (foreground && !needsAttach) return
        if (!sink.canNotify()) return
        requestAttachInteractionLocked(track)
        if (!foreground) {
            track.seenInBackground = true
            scheduleRenderLocked(forceImmediate = false)
        }
    }

    private fun ensureTrackLocked(sessionId: String): SessionTrack {
        tracks[sessionId]?.let { return it }
        val track = SessionTrack(sessionId = sessionId, startedAtMs = clockMs())
        tracks[sessionId] = track
        track.liveJob = scope.launch {
            presentation.live(sessionId).collect { view ->
                mutex.withLock {
                    val current = tracks[sessionId] ?: return@withLock
                    current.liveView = view
                    if (!isForeground.value && enabled && !dismissedByUser && sink.canNotify()) {
                        current.seenInBackground = true
                        requestAttachInteractionLocked(current)
                        scheduleRenderLocked(forceImmediate = false)
                    }
                }
            }
        }
        track.metaJob = scope.launch {
            val meta = loadSessionMeta(sessionId)
            mutex.withLock {
                val current = tracks[sessionId] ?: return@withLock
                current.meta = meta
                if (liveShowing && !isForeground.value && enabled && !dismissedByUser) {
                    scheduleRenderLocked(forceImmediate = false)
                }
            }
        }
        return track
    }

    private suspend fun loadSessionMeta(sessionId: String): LiveSessionMeta {
        val session = runSuspendCatching { sessions.getById(sessionId) }.getOrNull()
        val assistant = session?.assistantId?.takeIf(String::isNotBlank)
            ?.let { id -> runSuspendCatching { assistants.getById(id) }.getOrNull() }
        return LiveSessionMeta(
            title = session?.title.orEmpty(),
            assistantName = assistant?.name?.takeIf(String::isNotBlank) ?: "Mio",
            avatarPath = assistant?.avatar.orEmpty(),
        )
    }

    private fun attachAllHostsLocked() {
        tracks.values.forEach { requestAttachInteractionLocked(it) }
    }

    private fun requestAttachInteractionLocked(track: SessionTrack) {
        if (track.interactionClient != null || track.attachJob?.isActive == true) return
        track.attachJob = scope.launch {
            val client = try {
                interactions.attach(track.sessionId)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Throwable) {
                MineLog.w(TAG, "后台审批宿主挂载失败 sessionId=${track.sessionId}", e)
                null
            }
            mutex.withLock {
                track.attachJob = null
                if (client == null) return@withLock
                if (tracks[track.sessionId] !== track || !enabled || dismissedByUser) {
                    runCatching { client.close() }
                    return@withLock
                }
                track.interactionClient = client
                track.approvalJob = collectTrackFlow(track.sessionId, client.approvals) { t, list -> t.approvals = list }
                track.questionJob = collectTrackFlow(track.sessionId, client.questions) { t, list -> t.questions = list }
            }
        }
    }

    private fun <T> collectTrackFlow(
        sessionId: String,
        flow: kotlinx.coroutines.flow.Flow<T>,
        assign: (SessionTrack, T) -> Unit,
    ): Job = scope.launch {
        flow.collect { value ->
            mutex.withLock {
                val current = tracks[sessionId] ?: return@withLock
                assign(current, value)
                if (canDisplayLiveLocked()) scheduleRenderLocked(forceImmediate = true)
            }
        }
    }

    private fun detachInteractionLocked(track: SessionTrack) {
        track.attachJob?.cancel()
        track.attachJob = null
        track.approvalJob?.cancel()
        track.approvalJob = null
        track.questionJob?.cancel()
        track.questionJob = null
        track.approvals = emptyList()
        track.questions = emptyList()
        track.interactionClient?.let { client ->
            track.interactionClient = null
            runCatching { client.close() }
        }
    }

    private fun canDisplayLiveLocked(): Boolean = enabled && !isForeground.value && !dismissedByUser && sink.canNotify()

    private fun clearVisualAndHostsLocked() {
        tracks.values.forEach(::detachInteractionLocked)
        cancelLiveVisualLocked()
    }

    private fun cancelLiveVisualLocked() {
        throttleJob?.cancel()
        throttleJob = null
        if (liveShowing) {
            sink.cancelLive()
            liveShowing = false
        }
        lastRenderedModel = null
        lastAlertKey = null
    }

    private fun scheduleRenderLocked(forceImmediate: Boolean) {
        if (!canDisplayLiveLocked()) {
            cancelLiveVisualLocked()
            return
        }
        val model = LiveUpdateDerivation.derive(tracks.values.map(SessionTrack::toSnapshot))
        if (model == null) {
            cancelLiveVisualLocked()
            return
        }
        if (liveShowing && model == lastRenderedModel) return
        val now = clockMs()
        val stageChanged = model.stage != lastRenderedModel?.stage ||
            model.sessionId != lastRenderedModel?.sessionId ||
            model.alertKey != lastAlertKey
        val elapsed = now - lastRenderedAtMs
        if (forceImmediate || !liveShowing || stageChanged || elapsed >= STREAM_THROTTLE_MS) {
            throttleJob?.cancel()
            throttleJob = null
            postModelLocked(model, now)
        } else if (throttleJob == null) {
            val waitMs = (STREAM_THROTTLE_MS - elapsed).coerceAtLeast(1L)
            throttleJob = scope.launch {
                delay(waitMs)
                mutex.withLock {
                    throttleJob = null
                    scheduleRenderLocked(forceImmediate = true)
                }
            }
        }
    }

    private fun postModelLocked(model: LiveNotificationModel, nowMs: Long) {
        val shouldAlert = model.alertKey != null && model.alertKey != lastAlertKey
        sink.postLive(model, shouldAlert)
        liveShowing = true
        lastRenderedAtMs = nowMs
        lastRenderedModel = model
        if (model.alertKey != null) {
            lastAlertKey = model.alertKey
        } else if (model.stage != LiveStage.AWAITING_APPROVAL && model.stage != LiveStage.AWAITING_QUESTION) {
            lastAlertKey = null
        }
    }

    companion object {
        private const val TAG = "AgentLiveUpdate"
        const val STREAM_THROTTLE_MS = 800L
    }
}
