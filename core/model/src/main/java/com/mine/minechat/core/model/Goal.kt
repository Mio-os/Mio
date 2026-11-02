package com.mine.minechat.core.model

/**
 * 会话级目标（P5）：一句话目标 + 预算 + 状态。
 *
 * 生命周期：`goal_set` 创建 → 每轮收口自检（未完成 ⇒ 自动开下一轮）→
 * `goal_complete` 标完成 / 预算耗尽标 EXHAUSTED / 用户停止标 STOPPED。
 * 同一会话同时最多一个 active goal；新一轮 `goal_set` 覆盖旧 goal。
 */
data class Goal(
    val text: String,
    val status: Status = Status.ACTIVE,
    val turnCount: Int = 0,
    val maxTurns: Int = 10,
) {
    enum class Status { ACTIVE, COMPLETED, STOPPED, EXHAUSTED }

    /** 还要不要继续跑。 */
    val shouldContinue: Boolean get() = status == Status.ACTIVE && turnCount < maxTurns
}
