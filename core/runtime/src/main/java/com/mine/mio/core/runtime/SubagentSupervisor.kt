package com.mine.mio.core.runtime

import com.mine.mio.core.agent.orchestrate.SubagentLifecycleObserver
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionTurnResult
import com.mine.mio.core.model.ChatMessagePart
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope

// 子代理运行监督器：统一衔接持久化状态快照（冷启动 lost 对账）与无进展停滞监控（15m 指数退避提醒）。
class SubagentSupervisor(
    snapshotDir: File,
    private val sessions: SessionRepository,
    private val messages: MessageRepository,
    private val timeline: RuntimeTimeline,
    isStillRunning: (agentId: String) -> Boolean,
    isAwaitingApproval: suspend (agentId: String, parentSessionId: String) -> Boolean,
    clock: () -> Long = System::currentTimeMillis,
    initialStallThresholdMs: Long = SubagentStallMonitor.DEFAULT_INITIAL_THRESHOLD_MS,
    maxStallThresholdMs: Long = SubagentStallMonitor.DEFAULT_MAX_THRESHOLD_MS,
    stallCheckIntervalMs: Long = SubagentStallMonitor.DEFAULT_CHECK_INTERVAL_MS,
) : SubagentLifecycleObserver {

    val snapshots = SubagentSnapshotStore(dir = snapshotDir, clock = clock)

    val stallMonitor = SubagentStallMonitor(
        initialThresholdMs = initialStallThresholdMs,
        maxThresholdMs = maxStallThresholdMs,
        checkIntervalMs = stallCheckIntervalMs,
        clock = clock,
        isStillRunning = isStillRunning,
        isAwaitingApproval = isAwaitingApproval,
        onStallReport = { report -> appendNoticeToParent(report.parentSessionId, report.formatText()) },
    )

    fun start(scope: CoroutineScope) {
        stallMonitor.start(scope)
    }

    fun stop() {
        stallMonitor.stop()
    }

    suspend fun reconcileLostOnStartup(): List<SubagentSnapshot> =
        snapshots.reconcileLostOnStartup { lost ->
            appendNoticeToParent(lost.parentSessionId, SubagentSnapshotStore.formatLostNotice(lost))
        }

    override fun onStarted(agentId: String, parentSessionId: String, title: String) {
        snapshots.markRunning(agentId, parentSessionId, title)
        stallMonitor.register(agentId, parentSessionId, title)
    }

    override fun onProgress(agentId: String, activeTool: String?) {
        stallMonitor.recordProgress(agentId, activeTool)
    }

    override fun onTerminal(agentId: String, status: SessionTurnResult.Status) {
        val statusName = when (status) {
            SessionTurnResult.Status.COMPLETED -> SubagentSnapshotStore.STATUS_COMPLETED
            SessionTurnResult.Status.ABORTED -> SubagentSnapshotStore.STATUS_ABORTED
            SessionTurnResult.Status.FAILED -> SubagentSnapshotStore.STATUS_FAILED
        }
        snapshots.markTerminal(agentId, statusName)
        stallMonitor.unregister(agentId)
    }

    private suspend fun appendNoticeToParent(parentSessionId: String, text: String) {
        if (parentSessionId.isBlank()) return
        if (sessions.getById(parentSessionId) == null) return
        val parentMessageId = messages.getTimeline(parentSessionId).messages.lastOrNull()?.id
        messages.appendUser(
            sessionId = parentSessionId,
            id = "sub_notice_${UUID.randomUUID()}",
            parts = listOf(ChatMessagePart.Text(text)),
            parentId = parentMessageId,
            source = "subagent",
        )
        sessions.touch(parentSessionId)
        timeline.changed(parentSessionId)
    }
}
