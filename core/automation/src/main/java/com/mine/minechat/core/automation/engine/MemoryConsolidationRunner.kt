package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.model.AutomationEvent
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.MemoryScope

// 记忆沉淀 TaskRunner（2026-11-09 通用任务系统重构 D2 归一）：
// 记忆沉淀在自动化系统里的全部存在 = 一条注册的 SYSTEM 任务——六路直连触发退役，
// 触发点只发事件，本 runner 按事件名回调调度器对应方法；启停开关 = 自动化页那条任务的 Switch。
class MemoryConsolidationRunner(
    private val scheduler: MemoryConsolidationScheduler,
) : AutomationOrchestrator.TaskRunner {

    companion object {
        // 记忆沉淀系统任务 id（固定值；DB 行由 BootstrapService 幂等播种）
        const val TASK_ID = "builtin_memory_consolidation"
    }

    override val taskIds = setOf(TASK_ID)

    // 事件档 = 按事件回调调度器对应方法；手动档（event = null）= 全域整理（organize(GLOBAL) 同款路径）。
    // run 行记「已派发」终态——整理是异步启动的，真实结果走记忆自己的 run 账本。
    override suspend fun execute(task: AutomationTask, event: String?, payload: String?): AutomationRun {
        val started = System.currentTimeMillis()
        return try {
            when (event) {
                AutomationEvent.TURN_FINISHED -> payload?.let { scheduler.onTurnFinished(it) }
                AutomationEvent.SESSION_LEFT -> payload?.let { scheduler.onConversationLeft(it) }
                AutomationEvent.CONTEXT_COMPACTED -> payload?.let { scheduler.onContextCompacted(it) }
                AutomationEvent.APP_HIDDEN -> scheduler.onAppHidden()
                AutomationEvent.APP_STARTED -> scheduler.resumePending()
                else -> scheduler.organize(MemoryScope.global()) // 手动档 / 未知事件 = 全域整理
            }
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
