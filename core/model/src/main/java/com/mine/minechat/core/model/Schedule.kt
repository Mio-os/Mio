package com.mine.minechat.core.model

/** 定时唤醒触发形态（T3 五档）：一次性 / 每天 / 每周 / cron。 */
enum class ScheduleKind { ONCE, DAILY, WEEKLY, CRON }

/**
 * 定时唤醒条目（T3）：到点由宿主以「显式用户消息」拉起一轮对话。
 * [runAt] = 下次触发绝对时间（毫秒）；DAILY/WEEKLY/CRON 触发后由 [ScheduleMath] 重算，ONCE 触发后置 disabled。
 * v1 局限（明示）：进程死则定时器停，下次打开补投（启动补漏）；真闹钟 = T3b。
 */
data class Schedule(
    val id: String,
    val sessionId: String,
    val message: String,
    val kind: ScheduleKind,
    val runAt: Long,
    /** "HH:mm"（DAILY/WEEKLY 用）。 */
    val timeOfDay: String? = null,
    /** WEEKLY 用：ISO 周几（1=周一 … 7=周日）。 */
    val weekdays: List<Int> = emptyList(),
    /** CRON 用：五字段表达式（分 时 日 月 周）。 */
    val cron: String? = null,
    val createdAt: Long = 0L,
    val lastFiredAt: Long? = null,
    val enabled: Boolean = true,
)
