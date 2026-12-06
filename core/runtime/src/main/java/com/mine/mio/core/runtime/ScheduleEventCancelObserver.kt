package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundEventObserver
import com.mine.mio.core.model.ExecutionKind
import kotlinx.coroutines.flow.first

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
