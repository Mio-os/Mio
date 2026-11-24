package com.mine.mio.core.automation.trigger

import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.isSupportedSetup
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 时间触发引擎：30s 进程内轮询 + 系统 AlarmManager/JobScheduler 唤醒入口（tickNow），互斥防重入。
// 每次扫描或任务列表变更后回调最早下一次到期时间，交宿主层挂载系统唤醒。
class TimeTriggerEngine(
    private val taskRepo: AutomationRepository,
    private val onFire: suspend (AutomationTask) -> Unit,
    private val onDeliveryDue: (suspend (AutomationTask, Long?, Long) -> Unit)? = null,
) {
    companion object {
        const val TICK_MS = 30_000L
        const val MISS_THRESHOLD = 3
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tickMutex = Mutex()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var wakeupListener: ((Long?) -> Unit)? = null
    @Volatile private var started = false

    fun setWakeupListener(listener: (Long?) -> Unit) {
        wakeupListener = listener
    }

    // 启动进程内扫描与任务变化监听（幂等；由 BootstrapService 调一次）
    fun start() {
        if (started) return
        started = true
        scope.launch {
            while (isActive) {
                runCatching { tickNow() }
                delay(TICK_MS)
            }
        }
        scope.launch {
            taskRepo.tasks.collect { tasks ->
                val earliest = computeEarliestNextFire(tasks, System.currentTimeMillis())
                wakeupListener?.invoke(earliest)
            }
        }
    }

    // 单次互斥扫描（进程内定时与系统唤醒共用）：锁内只做快速到期判定与排期推进，长派发在锁外并发启动。
    suspend fun tickNow(): Long? {
        val pending = mutableListOf<suspend () -> Unit>()
        val earliest = tickMutex.withLock { tickLocked(pending) }
        pending.forEach { dispatch ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) { runCatching { dispatch() } }
        }
        return earliest
    }

    internal suspend fun tick() {
        tickNow()
    }

    private suspend fun tickLocked(pending: MutableList<suspend () -> Unit>): Long? {
        val now = System.currentTimeMillis()
        val tasks = taskRepo.tasks.first()
        var earliest: Long? = null
        for (task in tasks) {
            if (!task.enabled || !task.action.usesSchedule || !task.isSupportedSetup()) continue
            val timeTriggers = task.triggers.filter { it !is AutomationTrigger.Rounds }
            if (timeTriggers.isEmpty()) continue
            val nextFire = task.nextFireAt
            if (nextFire == null || nextFire <= now) {
                val next = minNextFire(timeTriggers, Instant.ofEpochMilli(now), task.createdAt)
                val firedAt = now.takeIf {
                    nextFire != null && timeTriggers.any { trigger ->
                        TriggerScheduler.nextFire(trigger, Instant.ofEpochMilli(nextFire - 1), task.createdAt) == nextFire
                    }
                }
                if (next == null && nextFire == null) continue
                if (onDeliveryDue != null && firedAt != null && (task.recipe != null || task.execution == com.mine.mio.core.model.ExecutionKind.SESSION_WAKE)) {
                    if (inFlight.add(task.id)) {
                        pending += {
                            try {
                                onDeliveryDue.invoke(task, next, firedAt)
                            } finally {
                                inFlight.remove(task.id)
                            }
                        }
                    }
                } else if (taskRepo.advanceSchedule(task, next, firedAt) && firedAt != null) {
                    pending += { onFire(task) }
                }
                if (next != null) earliest = earliest?.let { minOf(it, next) } ?: next
            } else {
                earliest = earliest?.let { minOf(it, nextFire) } ?: nextFire
            }
        }
        wakeupListener?.invoke(earliest)
        return earliest
    }

    internal fun computeEarliestNextFire(tasks: List<AutomationTask>, nowMs: Long): Long? {
        var earliest: Long? = null
        val nowInstant = Instant.ofEpochMilli(nowMs)
        for (task in tasks) {
            if (!task.enabled || !task.action.usesSchedule || !task.isSupportedSetup()) continue
            val timeTriggers = task.triggers.filter { it !is AutomationTrigger.Rounds }
            if (timeTriggers.isEmpty()) continue
            val candidate = task.nextFireAt ?: minNextFire(timeTriggers, nowInstant, task.createdAt) ?: continue
            earliest = earliest?.let { minOf(it, candidate) } ?: candidate
        }
        return earliest
    }

    private fun minNextFire(
        triggers: List<AutomationTrigger>,
        from: Instant,
        createdAt: Long,
    ): Long? = triggers.mapNotNull { TriggerScheduler.nextFire(it, from, createdAt) }.minOrNull()
}
