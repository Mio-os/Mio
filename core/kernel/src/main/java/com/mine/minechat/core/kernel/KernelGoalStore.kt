package com.mine.minechat.core.kernel

import com.mine.minechat.core.domain.tool.GoalAccess
import com.mine.minechat.core.model.Goal
import com.mine.minechat.core.model.RunSource
import java.util.concurrent.ConcurrentHashMap

// 会话级 goal 仓库（自 AgentKernel 拆出守 300 硬门）：内存表 + 落盘 + 用户取消 GOAL 轮的 disarm。
// E1（DSH goal-round-driver disarm 语义）：用户停止 GOAL 轮 = 解除自动续跑——goal 转 STOPPED
// 保留本体（"remove automatic authority while preserving the durable phase"）；
// 非 GOAL 取消不碰 goal；失败轮也不 disarm（DSH 只有 abort/max-tokens 才解除）。
internal class KernelGoalStore(
    private val store: KernelStore,
) {

    private val goals = ConcurrentHashMap<String, Goal>()

    // 该会话的 goal 读写口（工具 goal_set/goal_complete 与收口续跑共用）。
    fun access(sessionId: String): GoalAccess = object : GoalAccess {
        override fun get(sid: String): Goal? = this@KernelGoalStore.get(sessionId)

        override fun set(sid: String, goal: Goal?) = this@KernelGoalStore.set(sessionId, goal)
    }

    fun get(sessionId: String): Goal? = goals[sessionId]

    fun set(sessionId: String, goal: Goal?) {
        if (goal == null) goals.remove(sessionId) else goals[sessionId] = goal
        store.saveGoal(sessionId, goal)
    }

    // 启动对账回填：只进内存不回写（对账产物由调用方统一落盘）。
    fun restore(sessionId: String, goal: Goal) {
        goals[sessionId] = goal
    }

    fun remove(sessionId: String) {
        goals.remove(sessionId)
    }

    // 用户取消 GOAL 轮 = 解除 goal 自动续跑：ACTIVE → STOPPED（durable phase 不动，重新 goal_set 才恢复）。
    fun disarmIfGoalRun(rec: RunRecord?) {
        if (rec?.source != RunSource.GOAL) return
        val goal = goals[rec.sessionId] ?: return
        if (goal.status == Goal.Status.ACTIVE) {
            goals[rec.sessionId] = goal.copy(status = Goal.Status.STOPPED)
            store.saveGoal(rec.sessionId, goals.getValue(rec.sessionId))
        }
    }
}
