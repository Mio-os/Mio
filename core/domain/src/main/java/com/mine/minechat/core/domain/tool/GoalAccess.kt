package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.Goal

/**
 * 会话级目标读写口（P5）：工具（goal_set/goal_complete）与续跑（GoalContinuation）共用。
 *
 * 实现住内核（`AgentKernel.goalFor()`）；进程内 Map + KernelStore 落盘。
 */
interface GoalAccess {

    /** 该会话的 goal；null = 没有。 */
    fun get(sessionId: String): Goal?

    /** 写 / 清（null = 清除）。 */
    fun set(sessionId: String, goal: Goal?)

    companion object {
        val Noop: GoalAccess = object : GoalAccess {
            override fun get(sessionId: String): Goal? = null
            override fun set(sessionId: String, goal: Goal?) = Unit
        }
    }
}
