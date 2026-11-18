package com.mine.minechat.core.kernel

import com.mine.minechat.core.domain.tool.GoalAccess
import com.mine.minechat.core.domain.tool.CompletionExpiry
import com.mine.minechat.core.model.Goal
import com.mine.minechat.core.model.RunSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// 会话级 goal 仓库（自 AgentKernel 拆出守 300 硬门）：内存表 + 落盘 + 用户取消 GOAL 轮的 disarm。
// E1（DSH goal-round-driver disarm 语义）：用户停止 GOAL 轮 = 解除自动续跑——goal 转 STOPPED
// 保留本体（"remove automatic authority while preserving the durable phase"）；
// 非 GOAL 取消不碰 goal；失败轮也不 disarm（DSH 只有 abort/max-tokens 才解除）。
internal class KernelGoalStore(
    private val store: KernelStore,
    scope: CoroutineScope,
    private val nowMs: () -> Long,
) {

    private val contexts = mutableMapOf<String, com.mine.minechat.core.model.RunContext>()
    private val goals = mutableMapOf<String, Goal>()
    private val views = mutableMapOf<String, MutableStateFlow<Goal?>>()
    private val expiry = CompletionExpiry(scope, goals, nowMs) { sessionId -> write(sessionId, null) }

    // 该会话的 goal 读写口（工具 goal_set/goal_complete 与收口续跑共用）。
    fun access(boundSessionId: String): GoalAccess = object : GoalAccess {
        override fun get(sessionId: String): Goal? = this@KernelGoalStore.get(boundSessionId)

        override fun context(sessionId: String) = synchronized(goals) { contexts[boundSessionId] }
        override fun set(sessionId: String, goal: Goal?, context: com.mine.minechat.core.model.RunContext) = synchronized(goals) {
            setLocked(boundSessionId, goal)
            if (goal != null) contexts[boundSessionId] = context.continuation()
        }
        override fun set(sessionId: String, goal: Goal?) = this@KernelGoalStore.set(boundSessionId, goal)

        override fun compareAndSet(sessionId: String, expected: Goal, updated: Goal): Boolean = synchronized(goals) {
            if (goals[boundSessionId] !== expected) return@synchronized false
            setLocked(boundSessionId, updated)
            true
        }
    }

    fun bind(sessionId: String, context: com.mine.minechat.core.model.RunContext) = synchronized(goals) {
        if (goals[sessionId]?.status == Goal.Status.ACTIVE) contexts[sessionId] = context
    }

    fun observe(sessionId: String): StateFlow<Goal?> = synchronized(goals) {
        views.getOrPut(sessionId) { MutableStateFlow(goals[sessionId]) }
    }

    fun get(sessionId: String): Goal? = synchronized(goals) { goals[sessionId] }

    fun set(sessionId: String, goal: Goal?) = synchronized(goals) {
        contexts.remove(sessionId)
        setLocked(sessionId, goal)
    }

    private fun setLocked(sessionId: String, goal: Goal?) {
        val updated = if (goal?.status == Goal.Status.COMPLETED && goal.completedAt == null) {
            goal.copy(completedAt = nowMs())
        } else goal
        write(sessionId, updated)
    }

    private fun write(sessionId: String, goal: Goal?) {
        update(sessionId, goal)
        store.saveGoal(sessionId, goal)
    }

    private fun update(sessionId: String, goal: Goal?) {
        if (goal?.status != Goal.Status.ACTIVE) contexts.remove(sessionId)
        if (goal == null) { goals.remove(sessionId); contexts.remove(sessionId) } else goals[sessionId] = goal
        views[sessionId]?.value = goal
        expiry.update(sessionId, goal?.takeIf { it.status == Goal.Status.COMPLETED }?.completedAt)
    }

    fun restore(sessionId: String, goal: Goal) = synchronized(goals) {
        if (sessionId in goals) return@synchronized
        val completedAt = goal.completedAt
        when {
            goal.status != Goal.Status.COMPLETED -> update(sessionId, goal)
            completedAt == null -> setLocked(sessionId, goal)
            expiry.isExpired(completedAt) -> write(sessionId, null)
            else -> update(sessionId, goal)
        }
    }

    fun remove(sessionId: String) = synchronized(goals) {
        update(sessionId, null)
        views.remove(sessionId)
    }

    // 用户取消 GOAL 轮 = 解除 goal 自动续跑：ACTIVE → STOPPED（durable phase 不动，重新 goal_set 才恢复）。
    fun disarmIfGoalRun(rec: RunRecord?) = synchronized(goals) {
        if (rec?.source != RunSource.GOAL) return@synchronized
        val goal = goals[rec.sessionId] ?: return@synchronized
        if (goal.status == Goal.Status.ACTIVE) {
            write(rec.sessionId, goal.copy(status = Goal.Status.STOPPED))
            contexts.remove(rec.sessionId)
        }
    }
}
