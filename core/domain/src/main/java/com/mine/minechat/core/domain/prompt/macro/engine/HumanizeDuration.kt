package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.math.abs

/**
 * moment.duration(...).humanize() 移植 —— ST time-macros.js 的 {{timeDiff}}/{{idleDuration}}
 * 消费面（方案 §4.2；moment.js :5385-5512 逐字节，en locale 阈值表）。
 *
 * 语义要点（均对照源码）：
 * - createDuration(millis).abs() → 各单位从**原始浮点毫秒独立** Math.round（非链式取整）；
 * - 阈值 {ss:44, s:45, m:45, h:22, d:26, w:null, M:11}；w=null → 周分支不存在；
 *   'ss' 分支对整数秒不可达（seconds<=44 已被 's' 截获）——照源码原样保留；
 * - JS `||` 链：['m']/['h']/['d']/['M']/['y'] 无数值 → substituteTimeAgo 的 `number || 1` 补 1；
 * - isFuture = 原始**带符号**毫秒 > 0（pastFuture 用）；零差 + 后缀 → past 分支（'a few seconds ago'）；
 * - en relativeTime 全为普通字符串 → `output.replace(/%d/i, number)`；pastFuture → `%s` 替换；
 *   postformat 恒等；
 * - 时长无效（moment duration NaN → isValid false）→ 'Invalid date'（入参 null 建模）。
 */
internal object HumanizeDuration {

    private const val INVALID_DATE = "Invalid date"

    /** @param millis moment.duration 的毫秒数（带符号）；null = 无效时长（NaN）。 */
    fun humanize(millis: Long?, withSuffix: Boolean): String {
        if (millis == null) return INVALID_DATE
        val ms = abs(millis).toDouble()
        val dayFloat = ms / 86_400_000.0
        val seconds = Math.round(ms / 1_000.0)
        val minutes = Math.round(ms / 60_000.0)
        val hours = Math.round(ms / 3_600_000.0)
        val days = Math.round(dayFloat)
        val months = Math.round(dayFloat * 4800 / 146097) // as('M') = daysToMonths(as('d') 浮点)
        val years = Math.round(dayFloat * 4800 / 146097 / 12)

        val key: String
        val value: Long?
        when {
            seconds <= 44 -> { key = "s"; value = seconds }
            seconds < 45 -> { key = "ss"; value = seconds }
            minutes <= 1 -> { key = "m"; value = null }
            minutes < 45 -> { key = "mm"; value = minutes }
            hours <= 1 -> { key = "h"; value = null }
            hours < 22 -> { key = "hh"; value = hours }
            days <= 1 -> { key = "d"; value = null }
            days < 26 -> { key = "dd"; value = days }
            months <= 1 -> { key = "M"; value = null }
            months < 11 -> { key = "MM"; value = months }
            years <= 1 -> { key = "y"; value = null }
            else -> { key = "yy"; value = years }
        }

        val number = value?.takeIf { it != 0L } ?: 1L // substituteTimeAgo: number || 1
        var output = RELATIVE_TIME.getValue(key).replaceFirst(PERCENT_D, number.toString())
        if (withSuffix) {
            val format = if (millis > 0) "in %s" else "%s ago" // pastFuture: +this > 0 → future
            output = format.replaceFirst(PERCENT_S, output)
        }
        return output // postformat 恒等
    }

    /** moment en locale _relativeTime（humanize 消费键；%d 占位）。 */
    private val RELATIVE_TIME = mapOf(
        "s" to "a few seconds",
        "ss" to "%d seconds",
        "m" to "a minute",
        "mm" to "%d minutes",
        "h" to "an hour",
        "hh" to "%d hours",
        "d" to "a day",
        "dd" to "%d days",
        "M" to "a month",
        "MM" to "%d months",
        "y" to "a year",
        "yy" to "%d years",
    )

    private val PERCENT_D = Regex("%d", RegexOption.IGNORE_CASE)
    private val PERCENT_S = Regex("%s", RegexOption.IGNORE_CASE)
}
