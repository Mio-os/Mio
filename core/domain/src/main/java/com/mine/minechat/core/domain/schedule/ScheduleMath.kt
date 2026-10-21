package com.mine.minechat.core.domain.schedule

import com.mine.minechat.core.model.ScheduleKind
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 定时唤醒时间计算（T3 纯函数，JVM 直测）：五档 → 下次触发绝对时间（毫秒）。
 *  - ONCE：给定 runAt；DAILY：今天 HH:mm 已过则明天；WEEKLY：第一个匹配的 ISO 周几；
 *  - CRON：五字段（分 时 日 月 周）子集解析（`*` / 数字 / `a-b` / 逗号列表 / `星/步长`），逐分钟扫描上限一年。
 * 非法输入一律返回 null（工具层转可读错误），不抛异常。
 */
object ScheduleMath {

    fun parseTimeOfDay(value: String): Pair<Int, Int>? {
        val parts = value.trim().split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    /** 五档统一入口：返回下次触发毫秒（> now），非法 = null。 */
    fun nextRunAt(
        kind: ScheduleKind,
        now: Long,
        runAt: Long? = null,
        timeOfDay: String? = null,
        weekdays: List<Int> = emptyList(),
        cron: String? = null,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long? = when (kind) {
        ScheduleKind.ONCE -> runAt?.takeIf { it > now }
        ScheduleKind.DAILY -> {
            val (hour, minute) = timeOfDay?.let { parseTimeOfDay(it) } ?: return null
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atTime(hour, minute).atZone(zone)
            (if (today.toInstant().toEpochMilli() > now) today else today.plusDays(1)).toInstant().toEpochMilli()
        }
        ScheduleKind.WEEKLY -> {
            val (hour, minute) = timeOfDay?.let { parseTimeOfDay(it) } ?: return null
            if (weekdays.isEmpty() || weekdays.any { it !in 1..7 }) return null
            val start = Instant.ofEpochMilli(now).atZone(zone)
            for (offset in 0..14L) {
                val day = start.toLocalDate().plusDays(offset)
                if (day.dayOfWeek.value !in weekdays) continue
                val candidate = day.atTime(hour, minute).atZone(zone)
                if (candidate.toInstant().toEpochMilli() > now) return candidate.toInstant().toEpochMilli()
            }
            null
        }
        ScheduleKind.CRON -> {
            val spec = cron?.let { parseCron(it) } ?: return null
            nextCronRun(spec, now, zone)
        }
    }

    // ── cron 子集 ────────────────────────────────────────────────────────

    data class CronSpec(
        val minutes: Set<Int>,
        val hours: Set<Int>,
        val doms: Set<Int>,
        val months: Set<Int>,
        val dows: Set<Int>, // 1=周一…7=周日（输入 0 视为周日 7）
    )

    /** 五字段 cron 解析（周字段 0/7 = 周日）；字段越界/形状不对 = null。 */
    fun parseCron(expr: String): CronSpec? {
        val fields = expr.trim().split(Regex("\\s+"))
        if (fields.size != 5) return null
        val minutes = parseField(fields[0], 0, 59) ?: return null
        val hours = parseField(fields[1], 0, 23) ?: return null
        val doms = parseField(fields[2], 1, 31) ?: return null
        val months = parseField(fields[3], 1, 12) ?: return null
        val rawDows = parseField(fields[4], 0, 7) ?: return null
        val dows = rawDows.map { if (it == 0) 7 else it }.toSet()
        if (dows.any { it !in 1..7 }) return null
        return CronSpec(minutes, hours, doms, months, dows)
    }

    private fun parseField(field: String, min: Int, max: Int): Set<Int>? {
        val result = mutableSetOf<Int>()
        for (part in field.split(",")) {
            if (part.isEmpty()) return null
            val stepPart = part.split("/")
            if (stepPart.size > 2) return null
            val step = if (stepPart.size == 2) {
                (stepPart[1].toIntOrNull() ?: return null).takeIf { it > 0 } ?: return null
            } else 1
            val range = stepPart[0]
            val (lo, hi) = when {
                range == "*" -> min to max
                "-" in range -> {
                    val bounds = range.split("-")
                    if (bounds.size != 2) return null
                    val a = bounds[0].toIntOrNull() ?: return null
                    val b = bounds[1].toIntOrNull() ?: return null
                    a to b
                }
                else -> {
                    val v = range.toIntOrNull() ?: return null
                    v to v
                }
            }
            if (lo < min || hi > max || lo > hi) return null
            var v = lo
            while (v <= hi) {
                result += v
                v += step
            }
        }
        return result.ifEmpty { null }
    }

    private fun nextCronRun(spec: CronSpec, now: Long, zone: ZoneId): Long? {
        var cursor = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone).withSecond(0).withNano(0).plusMinutes(1)
        val limit = cursor.plusDays(366)
        while (cursor.isBefore(limit)) {
            if (cursor.minute in spec.minutes && cursor.hour in spec.hours &&
                cursor.dayOfMonth in spec.doms && cursor.monthValue in spec.months &&
                cursor.dayOfWeek.value in spec.dows
            ) {
                return cursor.atZone(zone).toInstant().toEpochMilli()
            }
            cursor = cursor.plusMinutes(1)
        }
        return null
    }

    /** 供工具层/运行时格式化（"MM-dd HH:mm"）。 */
    fun format(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val z: ZonedDateTime = Instant.ofEpochMilli(epochMs).atZone(zone)
        val mm = z.monthValue.toString().padStart(2, '0')
        val dd = z.dayOfMonth.toString().padStart(2, '0')
        val hh = z.hour.toString().padStart(2, '0')
        val mi = z.minute.toString().padStart(2, '0')
        return "$mm-$dd $hh:$mi"
    }

    /** 解析 "yyyy-MM-dd HH:mm"（本地时区）→ 毫秒；非法 null。 */
    fun parseDateTime(value: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val parts = value.trim().split(" ")
        if (parts.size != 2) return null
        val date = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: return null
        val (hour, minute) = parseTimeOfDay(parts[1]) ?: return null
        return date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    }

    /** 周几中文（1=周一）。 */
    fun weekdayName(day: Int): String = DayOfWeek.of(day.coerceIn(1, 7)).let {
        when (it) {
            DayOfWeek.MONDAY -> "周一"
            DayOfWeek.TUESDAY -> "周二"
            DayOfWeek.WEDNESDAY -> "周三"
            DayOfWeek.THURSDAY -> "周四"
            DayOfWeek.FRIDAY -> "周五"
            DayOfWeek.SATURDAY -> "周六"
            DayOfWeek.SUNDAY -> "周日"
        }
    }

    @Suppress("unused")
    private fun LocalTime.asMillisOfDay(): Long = toSecondOfDay() * 1000L
}
