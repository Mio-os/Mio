package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.RuntimeTimelineUpdate
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundEventObserver
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.kernel.RunRecord
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ExecutionKind
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first

class AgentRuntime internal constructor(
    val kernel: AgentKernel,
) {
    suspend fun awaitReady(): AgentKernel {
        kernel.recover()
        return kernel
    }
}

class RuntimeAgentQueries(private val runtime: AgentRuntime) : AgentQueries {
    override suspend fun run(runId: String) = runtime.awaitReady().getRun(RunId(runId))?.asView()

    override suspend fun awaitRun(runId: String) = runtime.awaitReady().awaitRun(RunId(runId))?.asView()

    override suspend fun runs() = runtime.awaitReady().runs().map { it.asView() }

    override suspend fun timeline(sessionId: String) = runtime.awaitReady().getTimeline(sessionId)

    private fun RunRecord.asView() = AgentRunView(
        runId.value, sessionId, source, AgentRunView.State.valueOf(state.name), resultMessageId, failureCode, startedAt,
    )
}

class RuntimeTimeline : RuntimeTimelineUpdates {
    private val stream = MutableSharedFlow<RuntimeTimelineUpdate>(extraBufferCapacity = 256)
    override val updates = stream

    fun changed(sessionId: String) {
        stream.tryEmit(RuntimeTimelineUpdate(sessionId))
    }

    internal fun committed(sessionId: String, message: ChatMessage, slotVersions: List<String>) {
        stream.tryEmit(
            RuntimeTimelineUpdate(
                sessionId = sessionId,
                replyId = message.id,
                parts = message.parts,
                committedMessage = message,
                slotVersions = slotVersions,
            ),
        )
    }
}

// 后台终态事件联动取消一次性定时唤醒（cancel_on_job_id）：
// 仅响应 FINISHED / FAILED 终态事件（不响应 PROGRESS 进度提醒），命中同会话且 cancelOnJobId == event.jobId 或 "*" 时自动撤销定时任务。
class ScheduleEventCancelObserver(
    private val automations: AutomationRepository,
) : BackgroundEventObserver {

    override suspend fun onEvent(event: AgentEvent) {
        if (event.kind != AgentEvent.Kind.FINISHED && event.kind != AgentEvent.Kind.FAILED) return
        if (event.sessionId.isBlank() || event.jobId.isBlank()) return
        val matched = automations.tasks.first().filter { task ->
            task.enabled &&
                task.execution == ExecutionKind.SESSION_WAKE &&
                task.anchorType == "SESSION" &&
                task.anchorId == event.sessionId &&
                (task.cancelOnJobId == event.jobId || task.cancelOnJobId == "*")
        }
        matched.forEach { task -> automations.delete(task.id) }
    }
}
