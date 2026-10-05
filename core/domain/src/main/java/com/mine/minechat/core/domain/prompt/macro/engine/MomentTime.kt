package com.mine.minechat.core.domain.prompt.macro.engine

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs

/**
 * moment 时间值 —— ST `moment()` / `moment().utc().utcOffset(n)` / `moment(string)` 移植
 * （方案 §4.2/R-22/D7/D8）。
 *
 * 结构（moment 内部 _d/_offset 的显式化）：
 * - [epochMillis] = **原始真 epoch**（moment `valueOf()` = `_d - _offset*60000`：utc().utcOffset(n)
 *   会把 _d 平移 +n 分钟再记 _offset=n，valueOf 还原为原值 —— X/x token 消费此字段）；
 * - [display] = 显示字段的读取瞬间：本地 = epoch 挂系统时区；固定偏移 = epoch 平移 offsetMinutes
 *   后挂 UTC（避开 ZoneOffset ±18h 限制，与 moment 的 _d 平移语义一致）；
 * - [offsetMinutes] = Z/ZZ token 的分钟偏移（本地 = 系统时区当时偏移）。
 *
 * [parse] = `moment(string)` 的**文档化子集**（R-22）：仅 ISO 8601 扩展/基本形的
 * 日期 + 可选时间（'T' 或空格分隔）+ 可选 Z/±HH:MM 偏移；无区 → 本地时区，有区 → 绝对瞬间。
 * 周日期（Www）/序数日（DDD）/RFC 2822/Date 构造回退/纯数字串均不支持 → null（invalid，
 * 消费方产出 'Invalid date'，同 moment isValid()=false 路径）。范围越界 → null
 * （moment checkOverflow → invalid）。偏移超 java.time ±18h → null（文档化偏差）。
 */
internal class MomentTime(
    val epochMillis: Long,
    val display: ZonedDateTime,
    val offsetMinutes: Int,
) {
    companion object {
        /** `moment()`：本地时区。 */
        fun local(millis: Long): MomentTime {
            val zdt = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
            return MomentTime(millis, zdt, zdt.offset.totalSeconds / 60)
        }

        /**
         * `moment().utc().utcOffset(input)`：moment getSetOffset —— `Math.abs(input) < 16`（恰 16
         * 视为分钟）→ input*60 分钟；否则 input 即分钟。显示瞬间 = epoch 平移偏移（见文件头）。
         */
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

        /** `moment(string).valueOf()`；不支持/无效 → null（消费方 → 'Invalid date'）。 */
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
                        // tz 形状 = [+-]HH:?MM（符号在 tz[0]）；阶段 6 Gate A 修复:
                        // 原 tz[1]/drop(2) 把符号后首位数字一并截掉 →「08:00」误读为 80h → 恒抛
                        // DateTimeException 被吞成 null（±HH:MM 偏移全灭;R-22 语料零命中故潜伏）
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
