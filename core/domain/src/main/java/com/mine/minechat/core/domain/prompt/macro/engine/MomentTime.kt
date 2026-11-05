package com.mine.minechat.core.domain.prompt.macro.engine

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs

// moment 时间值移植：epochMillis = 原始真 epoch（X/x 用），display = 显示字段读取瞬间，offsetMinutes = Z/ZZ 偏移。
// parse = moment(string) 的 ISO 8601 子集；不支持/越界 → null（消费方产出 'Invalid date'）。
internal class MomentTime(
    val epochMillis: Long,
    val display: ZonedDateTime,
    val offsetMinutes: Int,
) {
    companion object {
        // `moment()`：本地时区。
        fun local(millis: Long): MomentTime {
            val zdt = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
            return MomentTime(millis, zdt, zdt.offset.totalSeconds / 60)
        }

        // `moment().utc().utcOffset(input)`：|input|<16 视为小时（×60），否则分钟。
        fun utcOffset(millis: Long, input: Double): MomentTime {
            val offsetMinutes = (if (abs(input) < 16) input * 60 else input).toInt()
            val display = Instant.ofEpochMilli(millis + offsetMinutes * 60_000L).atZone(ZoneOffset.UTC)
            return MomentTime(millis, display, offsetMinutes)
        }

        private val ISO_EXTENDED = Regex(
            "^(\\d{4})-(\\d{2})-(\\d{2})(?:([T ])(\\d{2})(?::(\\d{2})(?::(\\d{2})(?:[.,](\\d+))?)?)?(Z|[+-]\\d{2}:?\\d{2})?)?$",
        )
        private val ISO_BASIC = Regex(
            "^(\\d{4})(\\d{2})(\\d{2})(?:([T ])(\\d{2})(?:(\\d{2})(?:(\\d{2})(?:[.,](\\d+))?)?)?(Z|[+-]\\d{2}:?\\d{2})?)?$",
        )

        // `moment(string).valueOf()`；不支持/无效 → null（消费方 → 'Invalid date'）。
        fun parse(input: String): Long? {
            val m = ISO_EXTENDED.matchEntire(input) ?: ISO_BASIC.matchEntire(input) ?: return null
            val g = m.groupValues
            val year = g[1].toInt()
            val month = g[2].toInt()
            val day = g[3].toInt()
            if (month < 1 || month > 12) return null
            if (day < 1 || day > YearMonth.of(year, month).lengthOfMonth()) return null
            var hour = 0
            var minute = 0
            var second = 0
            var milli = 0
            if (g[4].isNotEmpty()) {
                hour = g[5].toInt()
                if (g[6].isNotEmpty()) minute = g[6].toInt()
                if (g[7].isNotEmpty()) second = g[7].toInt()
                if (g[8].isNotEmpty()) milli = g[8].take(3).padEnd(3, '0').toInt()
                if (hour > 23 || minute > 59 || second > 59) return null
            }
            val ldt = LocalDateTime.of(year, month, day, hour, minute, second, milli * 1_000_000)
            return try {
                when (val tz = g[9]) {
                    "" -> ldt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    "Z" -> ldt.toInstant(ZoneOffset.UTC).toEpochMilli()
                    else -> {
                        // tz 形状 = [+-]HH:?MM（符号在 tz[0]）
                        val sign = if (tz[0] == '-') -1 else 1
                        val digits = tz.drop(1).replace(":", "")
                        val totalSeconds = sign * (digits.substring(0, 2).toInt() * 60 + digits.substring(2).toInt()) * 60
                        ldt.toInstant(ZoneOffset.ofTotalSeconds(totalSeconds)).toEpochMilli()
                    }
                }
            } catch (_: DateTimeException) {
                null // 偏移超 ±18h（moment 允许任意值，文档化偏差 → invalid）
            }
        }
    }
}
