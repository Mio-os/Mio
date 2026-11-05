package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.math.abs

// moment.duration().humanize() 移植：把毫秒时长转成人类可读相对时间，{{timeDiff}}/{{idleDuration}} 消费
internal object HumanizeDuration {

    private const val INVALID_DATE = "Invalid date"

    // millis 为 null 表示无效时长 → 'Invalid date'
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

    // moment en locale 相对时间模板（%d 为数字占位）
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
