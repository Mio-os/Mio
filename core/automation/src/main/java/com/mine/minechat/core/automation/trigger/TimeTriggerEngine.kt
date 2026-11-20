package com.mine.minechat.core.automation.trigger

import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.isSupportedSetup
import com.mine.minechat.core.model.AutomationTask
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// 时间触发引擎：30s tick 扫到期任务 → 回调派发；掉线补跑只取最新一次错过（不做全量补跑）。
// 2026-11-09 v2 多触发：nextFireAt = 全部时间触发器的最小值（Rounds 不参与时间面，由编排器事件评估）。
// 死人开关：连续错过计数超阈值 → 回调警示（任务列表角标消费）。
class TimeTriggerEngine(
    private val taskRepo: AutomationRepository,
    private val onFire: suspend (AutomationTask) -> Unit,
    private val onDeliveryDue: (suspend (AutomationTask, Long?, Long) -> Unit)? = null,
) {
    companion object {
        // 扫描间隔（30s tick，同 ScheduleRuntime 口径）
        const val TICK_MS = 30_000L

        // 死人开关阈值：连续错过 N 次未派发 = 警示
        const val MISS_THRESHOLD = 3
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // 启动扫描循环（进程级自持；由 BootstrapService 调一次）
    fun start() {
        scope.launch {
            while (isActive) {
                runCatching { tick() }
                delay(TICK_MS)
            }
        }
    }

    // 单次扫描：查启用的时间触发任务 → 首见算 nextFireAt → 到期即派发 + 算下一次
    internal suspend fun tick() {
        val now = System.currentTimeMillis()
        val tasks = taskRepo.tasks.first()
        for (task in tasks) {
            if (!task.enabled || !task.action.usesSchedule || !task.isSupportedSetup()) continue
            val timeTriggers = task.triggers.filter { it !is AutomationTrigger.Rounds }
            if (timeTriggers.isEmpty()) continue
            // 首见：算初始 nextFireAt（全部时间触发器取最小）并落库（下一次 tick 起参与到期判定）
            val nextFire = task.nextFireAt
            if (nextFire == null || nextFire <= now) {
                val next = minNextFire(timeTriggers, Instant.ofEpochMilli(now), task.createdAt)
                val firedAt = now.takeIf {
                    nextFire != null && timeTriggers.any { trigger ->
                        TriggerScheduler.nextFire(trigger, Instant.ofEpochMilli(nextFire - 1), task.createdAt) == nextFire
                    }
                }
                if (next == null && nextFire == null) continue
                if (onDeliveryDue != null && firedAt != null && (task.recipe != null || task.execution == com.mine.minechat.core.model.ExecutionKind.SESSION_WAKE)) {
                    onDeliveryDue.invoke(task, next, firedAt)
                } else if (taskRepo.advanceSchedule(task, next, firedAt) && firedAt != null) {
                    onFire(task)
                }
            }
        }
    }

    // 多触发取最小下一次到期；全部不再触发（一次性耗尽）= null
    private fun minNextFire(
        triggers: List<AutomationTrigger>,
        from: Instant,
        createdAt: Long,
    ): Long? = triggers.mapNotNull { TriggerScheduler.nextFire(it, from, createdAt) }.minOrNull()
}
