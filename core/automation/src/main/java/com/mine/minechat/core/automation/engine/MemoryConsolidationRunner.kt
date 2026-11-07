package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.MemoryScope

// 记忆沉淀 TaskRunner：编排器手动档入口（自动触发仍走记忆自己的调度器六路事件线）。
// 注册后记忆沉淀作为内置系统任务出现在自动化列表——可手动运行、可看 run 历史。
class MemoryConsolidationRunner(
    private val scheduler: MemoryConsolidationScheduler,
) : AutomationOrchestrator.TaskRunner {

    companion object {
        // 记忆沉淀系统任务 id（固定值；DB 行由 BootstrapService 幂等播种）
        const val TASK_ID = "builtin_memory_consolidation"
    }

    override val taskIds = setOf(TASK_ID)

    // 手动档 = 全域整理（organize(GLOBAL) 同款路径；run 结果从状态面读）
    override suspend fun execute(task: AutomationTask, onProgress: ((String) -> Unit)?): AutomationRun {
        val started = System.currentTimeMillis()
        return try {
            scheduler.organize(MemoryScope.global())
            // organize 是异步启动的；run 行记「已派发」终态，真实结果走记忆自己的 run 账本
            AutomationRun(
                taskId = task.id,
                startedAt = started,
                finishedAt = System.currentTimeMillis(),
                status = AutomationRunStatus.COMPLETED,
                durationMs = System.currentTimeMillis() - started,
            )
        } catch (t: Throwable) {
            AutomationRun(
                taskId = task.id,
                startedAt = started,
                finishedAt = System.currentTimeMillis(),
                status = AutomationRunStatus.FAILED,
                error = t.message ?: t.javaClass.simpleName,
                durationMs = System.currentTimeMillis() - started,
            )
        }
    }
}
