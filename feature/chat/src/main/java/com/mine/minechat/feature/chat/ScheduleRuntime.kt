package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.repository.ScheduleRepository
import com.mine.minechat.core.domain.schedule.ScheduleMath
import com.mine.minechat.core.model.Schedule
import com.mine.minechat.core.model.ScheduleKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 定时唤醒运行器（T3）：进程级单例（自持 scope，随进程活），30s 一轮扫「到期未投递」条目并广播 [wakes]；
 * 首次 tick 即启动补漏（上次进程死时已到点的条目补投）。投递成功由消费方调 [confirm]：
 * 一次性 → 停用；周期 → 重算下次。**v1 局限**：进程死则定时器停；真闹钟 = T3b（WorkManager）。
 */
class ScheduleRuntime(
    private val repo: ScheduleRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _wakes = MutableSharedFlow<Schedule>(extraBufferCapacity = 16)
    val wakes: SharedFlow<Schedule> = _wakes

    init {
        scope.launch {
            while (isActive) {
                runCatching { tick() }
                delay(TICK_MS)
            }
        }
    }

    private suspend fun tick() {
        val now = System.currentTimeMillis()
        repo.all()
            .filter { it.enabled && it.runAt <= now }
            .forEach { _wakes.tryEmit(it) }
    }

    /** 投递成功确认：推进条目状态（一次性停用 / 周期重算下次）。 */
    suspend fun confirm(schedule: Schedule) {
        val latest = repo.get(schedule.id) ?: return
        if (!latest.enabled) return
        val now = System.currentTimeMillis()
        if (latest.kind == ScheduleKind.ONCE) {
            repo.update(latest.copy(enabled = false, lastFiredAt = now))
        } else {
            val next = ScheduleMath.nextRunAt(
                latest.kind,
                now,
                timeOfDay = latest.timeOfDay,
                weekdays = latest.weekdays,
                cron = latest.cron,
            )
            repo.update(latest.copy(runAt = next ?: latest.runAt, lastFiredAt = now))
        }
    }

    companion object {
        const val TICK_MS = 30_000L
    }
}
