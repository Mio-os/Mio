package com.mine.minechat.core.automation.trigger

import com.mine.minechat.core.model.AutomationTrigger
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

// 触发器下一次到期时刻计算（时间五族；宿主真实时钟，绝不信模型自报时间）。
// Rounds 无固定到期时刻（turn_finished 信号逐会话评估）→ 恒 null，不参与时间面。
// 掉线补跑语义由 TimeTriggerEngine 收口（只取最新一次错过）。
object TriggerScheduler {

    // 计算下一次到期时刻（epoch ms）；null = 不再触发（一次性已过期/已耗尽/非时间触发器）
    fun nextFire(trigger: AutomationTrigger, from: Instant, createdAt: Long): Long? = when (trigger) {
        is AutomationTrigger.At ->
            if (trigger.instant > from.toEpochMilli()) trigger.instant else null

        is AutomationTrigger.After -> {
            val fireAt = createdAt + trigger.delaySeconds * 1000
            if (fireAt > from.toEpochMilli()) fireAt else null
        }

        is AutomationTrigger.Every -> {
            val interval = trigger.intervalSeconds.coerceAtLeast(60) * 1000
            val base = maxOf(createdAt, from.toEpochMilli())
            val elapsed = (base - createdAt) / interval
            createdAt + (elapsed + 1) * interval
        }

        is AutomationTrigger.Daily -> nextDaily(trigger, from)
        is AutomationTrigger.Weekly -> nextWeekly(trigger, from)
        is AutomationTrigger.Cron -> CronExpression.nextMatch(trigger.expression, trigger.zone, from)
        is AutomationTrigger.Rounds -> null // 轮次触发无固定到期时刻（事件面评估）
    }

    // 每日墙钟：下一个该时刻（IANA 时区；缺失时刻跳过 = 自然滚到下一天）
    private fun nextDaily(trigger: AutomationTrigger.Daily, from: Instant): Long? {
        val zone = ZoneId.of(trigger.zone)
        val time = parseTime(trigger.time) ?: return null
        var date = from.atZone(zone).toLocalDate()
        // 今天还没过 = 今天；否则明天起
        val todayAt = date.atTime(time).atZone(zone)
        if (todayAt.toInstant().isAfter(from)) {
            return todayAt.toInstant().toEpochMilli()
        }
        date = date.plusDays(1)
        // 最多扫 3 天（DST 缺失最多连续 1 天）
        repeat(3) {
            val candidate = date.atTime(time).atZone(zone)
            if (candidate.toInstant().isAfter(from)) {
                return candidate.toInstant().toEpochMilli()
            }
            date = date.plusDays(1)
        }
        return null
    }

    // 每周墙钟：下一个符合条件的星期几
    private fun nextWeekly(trigger: AutomationTrigger.Weekly, from: Instant): Long? {
        val zone = ZoneId.of(trigger.zone)
        val time = parseTime(trigger.time) ?: return null
        val days = trigger.weekdays.map { DayOfWeek.of(it.coerceIn(1, 7)) }.toSet()
        if (days.isEmpty()) return null
        var date = from.atZone(zone).toLocalDate()
        // 扫未来 14 天（最多跨两周）
        repeat(14) {
            val todayAt = date.atTime(time).atZone(zone)
            if (days.contains(date.dayOfWeek) && todayAt.toInstant().isAfter(from)) {
                return todayAt.toInstant().toEpochMilli()
            }
            date = date.plusDays(1)
        }
        return null
    }

    // 解析 HH:mm:ss（可带 1-3 位小数秒）
    private fun parseTime(time: String): LocalTime? = runCatching { LocalTime.parse(time) }.getOrNull()
}
