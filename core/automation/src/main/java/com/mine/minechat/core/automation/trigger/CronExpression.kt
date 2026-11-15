package com.mine.minechat.core.automation.trigger

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

// Unix 风格五段数字表达式，按本地日历选日期，按真实时刻检查时区跳变。
object CronExpression {
    private val space = Regex("\\s+")
    private val segment = Regex("([0-9]+|[*])(?:-([0-9]+))?(?:/([0-9]+))?")
    private val minutes = 0..59
    private val hours = 0..23
    private val days = 1..31
    private val months = 1..12
    private val weekdays = 0..7

    fun nextMatch(expression: String, zone: String, from: Instant): Long? {
        val fields = parse(expression) ?: return null
        val zoneId = try {
            ZoneId.of(zone)
        } catch (_: DateTimeException) {
            return null
        }
        var date = from.atZone(zoneId).toLocalDate()
        // 公历闰日最大相隔 8 年。额外一天覆盖从同日触发点之后起查的情况。
        val limit = date.plusYears(8).plusDays(1)
        while (!date.isAfter(limit)) {
            if (fields.matchesDate(date)) {
                nextOnDate(fields, date, zoneId, from)?.let { return it.toEpochMilli() }
            }
            date = date.plusDays(1)
        }
        return null
    }

    private fun nextOnDate(fields: CronFields, date: LocalDate, zone: ZoneId, from: Instant): Instant? {
        val rules = zone.rules
        var earliest: Instant? = null
        for (hour in fields.hour) {
            for (minute in fields.minute) {
                val local = LocalDateTime.of(date, LocalTime.of(hour, minute))
                val offsets = rules.getValidOffsets(local)
                for (offset in offsets) {
                    val candidate = local.toInstant(offset)
                    if (candidate > from && (earliest == null || candidate < earliest)) earliest = candidate
                }
                // 重复时段可能还有更早的真实时刻，直到走出重叠区再返回。
                if (earliest != null && offsets.size == 1) return earliest
            }
        }
        return earliest
    }

    private fun parse(expression: String): CronFields? {
        val parts = expression.trim().split(space)
        if (parts.size != 5) return null
        return CronFields(
            minute = parseField(parts[0], minutes) ?: return null,
            hour = parseField(parts[1], hours) ?: return null,
            day = parseField(parts[2], days) ?: return null,
            month = parseField(parts[3], months) ?: return null,
            weekday = parseField(parts[4], weekdays) ?: return null,
            eitherDay = !parts[2].startsWith("*") && !parts[4].startsWith("*"),
        )
    }

    private fun parseField(field: String, bounds: IntRange): Set<Int>? {
        val values = sortedSetOf<Int>()
        for (part in field.split(",")) {
            val match = segment.matchEntire(part) ?: return null
            val (first, last, stepText) = match.destructured
            val step = if (stepText.isEmpty()) 1 else stepText.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val start = if (first == "*") bounds.first else first.toIntOrNull() ?: return null
            val end = when {
                last.isNotEmpty() -> {
                    if (first == "*") return null
                    last.toIntOrNull() ?: return null
                }
                first == "*" || stepText.isNotEmpty() -> bounds.last
                else -> start
            }
            if (start !in bounds || end !in bounds || start > end) return null
            values += (start..end step step)
        }
        return values
    }

    private data class CronFields(
        val minute: Set<Int>,
        val hour: Set<Int>,
        val day: Set<Int>,
        val month: Set<Int>,
        val weekday: Set<Int>,
        val eitherDay: Boolean,
    ) {
        fun matchesDate(date: LocalDate): Boolean {
            if (date.monthValue !in month) return false
            val dayMatches = date.dayOfMonth in day
            val dow = date.dayOfWeek.value
            val weekdayMatches = dow in weekday || (dow == 7 && 0 in weekday)
            return if (eitherDay) dayMatches || weekdayMatches else dayMatches && weekdayMatches
        }
    }
}
