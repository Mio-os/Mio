package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.Goal

// 会话级目标读写口：工具（goal_set/goal_complete）与续跑共用；实现住内核。
interface GoalAccess {

    // 该会话的 goal；null = 没有。
    fun get(sessionId: String): Goal?

    fun context(sessionId: String): com.mine.minechat.core.model.RunContext? = null

    fun set(sessionId: String, goal: Goal?, context: com.mine.minechat.core.model.RunContext) = set(sessionId, goal)

    // 写 / 清（null = 清除）。
    fun set(sessionId: String, goal: Goal?)

    fun compareAndSet(sessionId: String, expected: Goal, updated: Goal): Boolean {
        if (get(sessionId) != expected) return false
        set(sessionId, updated)
        return true
    }

    companion object {
        val Noop: GoalAccess = object : GoalAccess {
            override fun get(sessionId: String): Goal? = null
            override fun set(sessionId: String, goal: Goal?) = Unit
        }
    }
}
