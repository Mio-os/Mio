package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 会话级目标：一句话目标 + 轮数预算 + 状态；同一会话最多一个 active，新一轮 goal_set 覆盖旧 goal
@Serializable
data class Goal(
    val text: String,
    val status: Status = Status.ACTIVE,
    val turnCount: Int = 0,
    val maxTurns: Int = 10,
    val completedAt: Long? = null,
) {
    enum class Status { ACTIVE, COMPLETED, STOPPED, EXHAUSTED }

    // 还要不要继续跑
    val shouldContinue: Boolean get() = status == Status.ACTIVE && turnCount < maxTurns
}
