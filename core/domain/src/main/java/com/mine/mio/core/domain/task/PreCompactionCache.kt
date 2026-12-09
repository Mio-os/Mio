package com.mine.mio.core.domain.task

import com.mine.mio.core.domain.session.BudgetOutcome
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred

// 会话级压缩单飞协调器与后台预压缩熔断器（纯 JVM，按会话隔离、零 Room 改动）：
// - 同一会话同时只跑一趟压缩；若后台 50% 预压缩正在跑，前台 75% 触顶或手动压缩直接 await 接管它，绝不撞车重压；
// - 后台预压缩连续失败 N 次自动熔断（不再白耗后台 Token），但绝不阻塞 75% 触顶压缩与手动压缩；
// - 任意一次压缩成功后立即清零失败计数。
class PreCompactionCache(
    private val maxConsecutiveFailures: Int = DEFAULT_MAX_FAILURES,
) {
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<BudgetOutcome>>()
    private val backgroundFailures = ConcurrentHashMap<String, AtomicInteger>()

    // 尝试为该会话登记一趟新的在飞压缩；返回 null 表示已有任务在跑（调用方可 await 或跳过）。
    fun tryStartFlight(sessionId: String): CompletableDeferred<BudgetOutcome>? {
        val deferred = CompletableDeferred<BudgetOutcome>()
        return if (inFlight.putIfAbsent(sessionId, deferred) == null) deferred else null
    }

    // 获取当前会话正在运行的压缩任务句柄（供 75% 触顶压缩/手动压缩接管等待）。
    fun currentFlight(sessionId: String): CompletableDeferred<BudgetOutcome>? = inFlight[sessionId]

    // 结束本次在飞压缩并唤醒所有等待者。
    fun finishFlight(
        sessionId: String,
        deferred: CompletableDeferred<BudgetOutcome>,
        outcome: BudgetOutcome,
    ) {
        inFlight.remove(sessionId, deferred)
        deferred.complete(outcome)
    }

    fun recordSuccess(sessionId: String) {
        backgroundFailures.remove(sessionId)
    }

    fun recordFailure(sessionId: String): Int =
        backgroundFailures.computeIfAbsent(sessionId) { AtomicInteger(0) }.incrementAndGet()

    fun isCircuitOpen(sessionId: String): Boolean =
        (backgroundFailures[sessionId]?.get() ?: 0) >= maxConsecutiveFailures

    fun clearSession(sessionId: String) {
        inFlight.remove(sessionId)?.cancel()
        backgroundFailures.remove(sessionId)
    }

    companion object {
        const val DEFAULT_MAX_FAILURES = 3
    }
}
