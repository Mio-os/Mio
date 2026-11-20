package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import kotlinx.coroutines.CancellationException

// 自动化已经选定一个主会话，本执行器将其实际结果登记到任务历史。
class MemoryConsolidationRunner(
    private val scheduler: MemoryConsolidationScheduler,
) : AutomationOrchestrator.TaskRunner {

    companion object {
        // 记忆沉淀系统任务 id（固定值；DB 行由 BootstrapService 幂等播种）
        const val TASK_ID = com.mine.minechat.core.model.MEMORY_CONSOLIDATION_TASK_ID
    }

    override val action = AutomationAction.MEMORY_CONSOLIDATE

    override suspend fun execute(task: AutomationTask, source: TriggerSource, payload: String?): AutomationRun {
        val started = System.currentTimeMillis()
        val run = try {
            val sessionId = payload ?: task.anchorId.takeIf { task.anchorType == "SESSION" }
                ?: return runOf(task, started, AutomationRunStatus.SKIPPED, "缺少来源会话")
            val result = scheduler.consolidateSession(sessionId, task)
            when {
                result.error != null -> runOf(task, started, AutomationRunStatus.FAILED, result.error)
                result.skippedReason != null -> runOf(task, started, AutomationRunStatus.SKIPPED, result.skippedReason)
                else -> runOf(task, started, AutomationRunStatus.COMPLETED)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            runOf(task, started, AutomationRunStatus.FAILED, t.message ?: t.javaClass.simpleName)
        }
        return run
    }

    private fun runOf(task: AutomationTask, started: Long, status: AutomationRunStatus, error: String? = null) =
        AutomationRun(
            taskId = task.id,
            startedAt = started,
            finishedAt = System.currentTimeMillis(),
            status = status,
            error = error,
            durationMs = System.currentTimeMillis() - started,
        )
}
