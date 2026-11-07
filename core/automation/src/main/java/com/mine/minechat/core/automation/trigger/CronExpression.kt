package com.mine.minechat.core.automation.trigger

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

// 五段 Vixie cron 解析与下一匹配（分 时 日 月 周；宿主时钟，显式时区）。
// 语义：两日字段同时受限时 OR 匹配（Vixie 标准）；缺时刻跳过（DST 自然处理）。
object CronExpression {

    // 计算下一次匹配时刻（epoch ms）；null = 解析失败或 366 天内无匹配
    fun nextMatch(expression: String, zone: String, from: Instant): Long? {
        val fields = parse(expression) ?: return null
        val zoneId = ZoneId.of(zone)
        var candidate = from.atZone(zoneId).toLocalDateTime().plusMinutes(1)
            .truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        val limit = candidate.plusDays(366)
        while (candidate.isBefore(limit)) {
            if (matches(fields, candidate)) {
                return candidate.atZone(zoneId).toInstant().toEpochMilli()
            }
            candidate = candidate.plusMinutes(1)
        }
        return null
    }

    // 解析五段表达式
    private fun parse(expr: String): CronFields? {
        val parts = expr.trim().split(Regex("\\s+"))
        if (parts.size != 5) return null
        return CronFields(
            minute = parseField(parts[0], 0, 59) ?: return null,
            hour = parseField(parts[1], 0, 23) ?: return null,
            dayOfMonth = parseField(parts[2], 1, 31) ?: return null,
            month = parseField(parts[3], 1, 12) ?: return null,
            dayOfWeek = parseField(parts[4], 0, 7) ?: return null,
        )
    }
    private fun parseField(field: String, min: Int, max: Int): Set<Int>? {
        val values = mutableSetOf<Int>()
        for (part in field.split(",")) {
            val trimmed = part.trim()
            when {
                trimmed == "*" -> return (min..max).toSet()
                trimmed.startsWith("*/") -> {
                    val step = trimmed.substring(2).toIntOrNull() ?: return null
                    values += (min..max).filter { (it - min) % step == 0 }
                }
                trimmed.contains("/") -> {
                    val rangeParts = trimmed.split("/")
                    if (rangeParts.size != 2) return null
                    val range = parseRange(rangeParts[0], min, max) ?: return null
                    val step = rangeParts[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
                    values += range.filter { (it - range.first()) % step == 0 }
                }
                else -> {
                    values += parseRange(trimmed, min, max) ?: return null
                }
            }
        }
        return values.ifEmpty { null }
    }

    private fun parseRange(part: String, min: Int, max: Int): Set<Int>? {
        return when {
            part.contains("-") -> {
                val bounds = part.split("-")
                if (bounds.size != 2) return null
                val lo = bounds[0].toIntOrNull()?.coerceIn(min, max) ?: return null
                val hi = bounds[1].toIntOrNull()?.coerceIn(min, max) ?: return null
                (lo..hi).toSet()
            }
            else -> {
                val v = part.toIntOrNull()?.coerceIn(min, max) ?: return null
                setOf(v)
            }
        }
    }

    // 匹配判定（两日字段同时非全量 = OR；Vixie 标准）
    private fun matches(fields: CronFields, time: LocalDateTime): Boolean {
        if (time.minute !in fields.minute) return false
        if (time.hour !in fields.hour) return false
        if (time.monthValue !in fields.month) return false
        val domRestricted = fields.dayOfMonth.size < 31
        val dowRestricted = fields.dayOfWeek.size < 8
        val dowMatches = time.dayOfWeek.value.let { dow ->
            // Vixie: 0 和 7 都是周日
            val normalizedDow = if (dow == 7) 0 else dow
            normalizedDow in fields.dayOfWeek || dow in fields.dayOfWeek
        }
        val domMatches = time.dayOfMonth in fields.dayOfMonth
        return when {
            domRestricted && dowRestricted -> domMatches || dowMatches
            domRestricted -> domMatches
            dowRestricted -> dowMatches
            else -> true
        }
    }

    private data class CronFields(
        val minute: Set<Int>,
        val hour: Set<Int>,
        val dayOfMonth: Set<Int>,
        val month: Set<Int>,
        val dayOfWeek: Set<Int>,
    )
}
