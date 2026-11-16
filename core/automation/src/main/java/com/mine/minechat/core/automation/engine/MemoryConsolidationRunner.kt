package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import kotlinx.coroutines.CancellationException

// 记忆沉淀 TaskRunner（2026-11-09 v2 瘦身：事件路由退役——判据已上移为任务上的触发器，
// 本 runner 只剩「跑一次沉淀」的执行体路由）：
// payload（Rounds 命中会话）→ 会话路；时间/手动按锚：SESSION → 会话路，ASSISTANT → 批量，
// GLOBAL → 全域路（手动档 = 全库整理 fullReview）。run 记真实终态（失败/跳过如实入账）。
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
            val result = when {
                !payload.isNullOrBlank() -> scheduler.consolidateSession(payload, task)
                task.anchorType == "SESSION" -> scheduler.consolidateSession(task.anchorId, task)
                task.anchorType == "ASSISTANT" -> {
                    scheduler.consolidateAssistant(task.anchorId, task)
                    null
                }
                else -> scheduler.consolidateGlobal(
                    fullReview = source == TriggerSource.MANUAL,
                    task = task,
                )
            }
            when {
                result?.error != null -> runOf(task, started, AutomationRunStatus.FAILED, result.error)
                result?.skippedReason != null -> runOf(task, started, AutomationRunStatus.SKIPPED, result.skippedReason)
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
